#include <jni.h>
#include <android/native_window_jni.h>
#include <android/native_window.h>
#include <android/log.h>
#include <dlfcn.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>
#include <mutex>
#include <iterator>
#include "libretro.h"

#define LOG_TAG "NasArcadeLibretro"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
void* coreHandle = nullptr;
ANativeWindow* windowHandle = nullptr;
std::string systemDir, saveDir;
std::atomic<jlong> frameIntervalMillis{16};
retro_pixel_format pixelFormat = RETRO_PIXEL_FORMAT_0RGB1555;
std::vector<uint8_t> lastFrame;
std::vector<int16_t> pendingAudioSamples;
unsigned frameWidth = 0, frameHeight = 0;
std::atomic<bool> buttons[RETRO_DEVICE_ID_JOYPAD_R3 + 1] = {};
std::mutex coreMutex;
JavaVM* javaVm = nullptr;
jobject engineObject = nullptr;
jmethodID audioSamplesMethod = nullptr;
jmethodID audioInitMethod = nullptr;
jmethodID audioStopMethod = nullptr;
bool coreInitialized = false;
bool gameLoaded = false;

#define CORE_FN(ret, name, args) using name##_t = ret (*) args; name##_t p_##name = nullptr
CORE_FN(void, retro_init, (void));
CORE_FN(void, retro_deinit, (void));
CORE_FN(unsigned, retro_api_version, (void));
CORE_FN(void, retro_get_system_info, (struct retro_system_info*));
CORE_FN(void, retro_get_system_av_info, (struct retro_system_av_info*));
CORE_FN(void, retro_set_environment, (retro_environment_t));
CORE_FN(void, retro_set_video_refresh, (retro_video_refresh_t));
CORE_FN(void, retro_set_audio_sample, (retro_audio_sample_t));
CORE_FN(void, retro_set_audio_sample_batch, (retro_audio_sample_batch_t));
CORE_FN(void, retro_set_input_poll, (retro_input_poll_t));
CORE_FN(void, retro_set_input_state, (retro_input_state_t));
CORE_FN(bool, retro_load_game, (const struct retro_game_info*));
CORE_FN(void, retro_unload_game, (void));
CORE_FN(void, retro_run, (void));
CORE_FN(void*, retro_get_memory_data, (unsigned));
CORE_FN(size_t, retro_get_memory_size, (unsigned));
#undef CORE_FN

void drawFrame(const void* data, unsigned width, unsigned height, size_t pitch) {
    if (!data || !width || !height || !windowHandle) return;
    if (width > 4096 || height > 4096) return;
    frameWidth = width; frameHeight = height;
    lastFrame.resize(static_cast<size_t>(width) * height * 4);
    const auto* src = static_cast<const uint8_t*>(data);
    for (unsigned y = 0; y < height; ++y) {
        const uint8_t* row = src + y * pitch;
        for (unsigned x = 0; x < width; ++x) {
            uint8_t r=0,g=0,b=0;
            if (pixelFormat == RETRO_PIXEL_FORMAT_XRGB8888) {
                const uint32_t px = reinterpret_cast<const uint32_t*>(row)[x];
                r=(px>>16)&255; g=(px>>8)&255; b=px&255;
            } else if (pixelFormat == RETRO_PIXEL_FORMAT_RGB565) {
                const uint16_t px = reinterpret_cast<const uint16_t*>(row)[x];
                r=((px>>11)&31)*255/31; g=((px>>5)&63)*255/63; b=(px&31)*255/31;
            } else {
                const uint16_t px = reinterpret_cast<const uint16_t*>(row)[x];
                r=((px>>10)&31)*255/31; g=((px>>5)&31)*255/31; b=(px&31)*255/31;
            }
            const size_t i=(static_cast<size_t>(y)*width+x)*4;
            lastFrame[i]=r; lastFrame[i+1]=g; lastFrame[i+2]=b; lastFrame[i+3]=255;
        }
    }
    ANativeWindow_setBuffersGeometry(windowHandle, width, height, WINDOW_FORMAT_RGBA_8888);
    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(windowHandle, &buffer, nullptr) == 0) {
        auto* dst=static_cast<uint8_t*>(buffer.bits);
        for (unsigned y=0; y<height; ++y)
            memcpy(dst + y*buffer.stride*4, lastFrame.data()+static_cast<size_t>(y)*width*4, width*4);
        ANativeWindow_unlockAndPost(windowHandle);
    }
}

void video_cb(const void* data, unsigned w, unsigned h, size_t pitch) { drawFrame(data,w,h,pitch); }
void deliverAudio(const int16_t* samples, size_t frames) {
    if (!javaVm || !engineObject || !audioSamplesMethod || !samples || frames == 0) return;
    JNIEnv* env = nullptr;
    bool attached = false;
    jint state = javaVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (state == JNI_EDETACHED) {
        if (javaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    } else if (state != JNI_OK) return;
    const size_t count = std::min(frames * 2, static_cast<size_t>(32768));
    jshortArray buffer = env->NewShortArray(static_cast<jsize>(count));
    if (buffer) {
        env->SetShortArrayRegion(buffer, 0, static_cast<jsize>(count), reinterpret_cast<const jshort*>(samples));
        env->CallVoidMethod(engineObject, audioSamplesMethod, buffer);
        env->DeleteLocalRef(buffer);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    if (attached) javaVm->DetachCurrentThread();
}
void flushPendingAudio() {
    if (pendingAudioSamples.empty()) return;
    deliverAudio(pendingAudioSamples.data(), pendingAudioSamples.size() / 2);
    pendingAudioSamples.clear();
}
void audio_cb(int16_t left, int16_t right) {
    pendingAudioSamples.push_back(left);
    pendingAudioSamples.push_back(right);
    if (pendingAudioSamples.size() >= 4096) flushPendingAudio();
}
size_t audio_batch_cb(const int16_t* samples, size_t frames) {
    flushPendingAudio();
    deliverAudio(samples, frames);
    return frames;
}
void input_poll_cb() {}
int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port || device != RETRO_DEVICE_JOYPAD || index || id > RETRO_DEVICE_ID_JOYPAD_R3) return 0;
    return buttons[id].load() ? 1 : 0;
}

bool environment_cb(unsigned cmd, void* data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            *static_cast<bool*>(data)=true; return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            const auto requested=*static_cast<retro_pixel_format*>(data);
            if (requested != RETRO_PIXEL_FORMAT_0RGB1555 &&
                requested != RETRO_PIXEL_FORMAT_RGB565 &&
                requested != RETRO_PIXEL_FORMAT_XRGB8888) return false;
            pixelFormat=requested; return true;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            *static_cast<const char**>(data)=systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            *static_cast<const char**>(data)=saveDir.c_str(); return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME: return true;
        default: return false;
    }
}

template<typename T> bool loadSymbol(T& target, const char* name) {
    target=reinterpret_cast<T>(dlsym(coreHandle,name));
    if (!target) LOGE("Core missing symbol %s",name);
    return target != nullptr;
}

void saveSram(const std::string& path) {
    if (!p_retro_get_memory_data || !p_retro_get_memory_size) return;
    void* memory=p_retro_get_memory_data(RETRO_MEMORY_SAVE_RAM);
    size_t size=p_retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    if (!memory || !size || size > 64*1024*1024) return;
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (out) out.write(static_cast<const char*>(memory), static_cast<std::streamsize>(size));
}

void releaseSession(JNIEnv* env) {
    if (coreHandle) {
        if (gameLoaded && p_retro_unload_game) p_retro_unload_game();
        if (coreInitialized && p_retro_deinit) p_retro_deinit();
        dlclose(coreHandle);
        coreHandle = nullptr;
    }
    coreInitialized = false;
    gameLoaded = false;
    if (windowHandle) { ANativeWindow_release(windowHandle); windowHandle = nullptr; }
    if (engineObject) { env->DeleteGlobalRef(engineObject); engineObject = nullptr; }
    audioSamplesMethod = nullptr;
    audioInitMethod = nullptr;
    audioStopMethod = nullptr;
    javaVm = nullptr;
    p_retro_init = nullptr;
    p_retro_deinit = nullptr;
    p_retro_api_version = nullptr;
    p_retro_get_system_info = nullptr;
    p_retro_get_system_av_info = nullptr;
    p_retro_set_environment = nullptr;
    p_retro_set_video_refresh = nullptr;
    p_retro_set_audio_sample = nullptr;
    p_retro_set_audio_sample_batch = nullptr;
    p_retro_set_input_poll = nullptr;
    p_retro_set_input_state = nullptr;
    p_retro_load_game = nullptr;
    p_retro_unload_game = nullptr;
    p_retro_run = nullptr;
    p_retro_get_memory_data = nullptr;
    p_retro_get_memory_size = nullptr;
    frameIntervalMillis.store(16);
    pendingAudioSamples.clear();
}

extern "C" JNIEXPORT jstring JNICALL
Java_tv_nasarcade_LibretroEngine_nativeStart(JNIEnv* env, jobject thiz, jstring corePath,
                                             jstring romPath, jstring sramPath, jobject surface,
                                             jstring systemPath, jstring savePath) {
    std::lock_guard<std::mutex> lock(coreMutex);
    const char* c=env->GetStringUTFChars(corePath,nullptr);
    const char* r=env->GetStringUTFChars(romPath,nullptr);
    const char* s=env->GetStringUTFChars(sramPath,nullptr);
    const char* sys=env->GetStringUTFChars(systemPath,nullptr);
    const char* sav=env->GetStringUTFChars(savePath,nullptr);
    std::string core(c), rom(r), sram(s); systemDir=sys; saveDir=sav;
    env->ReleaseStringUTFChars(corePath,c); env->ReleaseStringUTFChars(romPath,r);
    env->ReleaseStringUTFChars(sramPath,s); env->ReleaseStringUTFChars(systemPath,sys);
    env->ReleaseStringUTFChars(savePath,sav);

    env->GetJavaVM(&javaVm);
    engineObject=env->NewGlobalRef(thiz);
    jclass engineClass=env->GetObjectClass(thiz);
    audioSamplesMethod=env->GetMethodID(engineClass,"onAudioSamples","([S)V");
    audioInitMethod=env->GetMethodID(engineClass,"onAudioInit","(D)V");
    audioStopMethod=env->GetMethodID(engineClass,"onAudioStop","()V");
    env->DeleteLocalRef(engineClass);
    windowHandle=ANativeWindow_fromSurface(env,surface);
    if (!windowHandle) {
        releaseSession(env);
        return env->NewStringUTF("Could not attach video surface.");
    }
    coreHandle=dlopen(core.c_str(),RTLD_NOW|RTLD_LOCAL);
    if (!coreHandle) {
        const char* err=dlerror();
        const std::string message = err ? err : "Unable to load core.";
        releaseSession(env);
        return env->NewStringUTF(message.c_str());
    }
    bool ok =
        loadSymbol(p_retro_api_version,"retro_api_version") &&
        loadSymbol(p_retro_init,"retro_init") && loadSymbol(p_retro_deinit,"retro_deinit") &&
        loadSymbol(p_retro_get_system_info,"retro_get_system_info") &&
        loadSymbol(p_retro_get_system_av_info,"retro_get_system_av_info") &&
        loadSymbol(p_retro_set_environment,"retro_set_environment") &&
        loadSymbol(p_retro_set_video_refresh,"retro_set_video_refresh") &&
        loadSymbol(p_retro_set_audio_sample,"retro_set_audio_sample") &&
        loadSymbol(p_retro_set_audio_sample_batch,"retro_set_audio_sample_batch") &&
        loadSymbol(p_retro_set_input_poll,"retro_set_input_poll") &&
        loadSymbol(p_retro_set_input_state,"retro_set_input_state") &&
        loadSymbol(p_retro_load_game,"retro_load_game") &&
        loadSymbol(p_retro_run,"retro_run") &&
        loadSymbol(p_retro_unload_game,"retro_unload_game") &&
        loadSymbol(p_retro_get_memory_data,"retro_get_memory_data") &&
        loadSymbol(p_retro_get_memory_size,"retro_get_memory_size");
    if (!ok) {
        releaseSession(env);
        return env->NewStringUTF("Core is missing required libretro API functions.");
    }
    if (p_retro_api_version()!=RETRO_API_VERSION) {
        releaseSession(env);
        return env->NewStringUTF("Unsupported libretro API version.");
    }
    p_retro_set_environment(environment_cb);
    p_retro_set_video_refresh(video_cb); p_retro_set_audio_sample(audio_cb);
    p_retro_set_audio_sample_batch(audio_batch_cb); p_retro_set_input_poll(input_poll_cb);
    p_retro_set_input_state(input_state_cb);
    p_retro_init();
    coreInitialized = true;

    std::ifstream in(rom,std::ios::binary);
    if (!in) {
        releaseSession(env);
        return env->NewStringUTF("Cannot open staged ROM.");
    }
    std::vector<uint8_t> bytes((std::istreambuf_iterator<char>(in)),{});
    retro_game_info game{}; game.path=rom.c_str(); game.data=bytes.data(); game.size=bytes.size(); game.meta=nullptr;
    if (!p_retro_load_game(&game)) {
        releaseSession(env);
        return env->NewStringUTF("This core rejected the ROM.");
    }
    gameLoaded = true;
    retro_system_av_info avInfo{};
    p_retro_get_system_av_info(&avInfo);
    if (avInfo.timing.fps > 1.0 && avInfo.timing.fps < 1000.0) {
        frameIntervalMillis.store(static_cast<jlong>(1000.0 / avInfo.timing.fps + 0.5));
    } else {
        frameIntervalMillis.store(16);
    }
    if (audioInitMethod && engineObject) env->CallVoidMethod(engineObject,audioInitMethod,static_cast<jdouble>(avInfo.timing.sample_rate));
    // Restore the SRAM snapshot downloaded from the NAS, when exposed by the core.
    if (p_retro_get_memory_data && p_retro_get_memory_size) {
        void* memory=p_retro_get_memory_data(RETRO_MEMORY_SAVE_RAM);
        size_t capacity=p_retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
        std::ifstream saveIn(sram,std::ios::binary);
        if (memory && capacity && saveIn) {
            std::vector<char> saved((std::istreambuf_iterator<char>(saveIn)),{});
            memcpy(memory,saved.data(),std::min(capacity,saved.size()));
        }
    }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeRunFrame(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(coreMutex);
    if (p_retro_run) p_retro_run();
}

extern "C" JNIEXPORT jlong JNICALL
Java_tv_nasarcade_LibretroEngine_nativeFrameIntervalMillis(JNIEnv*, jobject) {
    return frameIntervalMillis.load();
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeSetButton(JNIEnv*, jobject, jint id, jboolean down) {
    if (id>=0 && id<=RETRO_DEVICE_ID_JOYPAD_R3) buttons[id].store(down == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeStop(JNIEnv* env, jobject, jstring saveFile) {
    std::lock_guard<std::mutex> lock(coreMutex);
    flushPendingAudio();
    if (engineObject && audioStopMethod) env->CallVoidMethod(engineObject,audioStopMethod);
    if (coreHandle) {
        const char* p=env->GetStringUTFChars(saveFile,nullptr);
        saveSram(p); env->ReleaseStringUTFChars(saveFile,p);
    }
    releaseSession(env);
}
