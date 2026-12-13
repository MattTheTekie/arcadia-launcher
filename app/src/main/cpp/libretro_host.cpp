#include <jni.h>
#include <android/native_window_jni.h>
#include <android/native_window.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <dlfcn.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <fstream>
#include <string>
#include <vector>
#include <mutex>
#include <iterator>
#include <unordered_map>
#include <cstdarg>
#include "libretro.h"

#define LOG_TAG "NasArcadeLibretro"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
void* coreHandle = nullptr;
ANativeWindow* windowHandle = nullptr;
std::string systemDir, saveDir, coreLibraryPath;
std::unordered_map<std::string, std::string> coreOptions;
std::atomic<jlong> frameIntervalMillis{16};
std::atomic<int> crtScanlineStrength{0};
EGLDisplay eglDisplay = EGL_NO_DISPLAY;
EGLSurface eglSurface = EGL_NO_SURFACE;
EGLContext eglContext = EGL_NO_CONTEXT;
GLuint crtProgram = 0;
GLuint frameTexture = 0;
int textureWidth = 0, textureHeight = 0;
GLint scanlineUniform = -1;
retro_pixel_format pixelFormat = RETRO_PIXEL_FORMAT_0RGB1555;
std::vector<uint8_t> lastFrame;
std::vector<int16_t> pendingAudioSamples;
unsigned frameWidth = 0, frameHeight = 0;
std::atomic<bool> buttons[4][RETRO_DEVICE_ID_JOYPAD_R3 + 1] = {};
std::atomic<int16_t> analogAxes[4][2][2] = {};
std::atomic<int16_t> pointerAxes[4][2] = {};
std::atomic<bool> pointerPressed[4] = {};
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
CORE_FN(void, retro_reset, (void));
CORE_FN(void*, retro_get_memory_data, (unsigned));
CORE_FN(size_t, retro_get_memory_size, (unsigned));
using retro_serialize_size_fn = size_t (*)();
using retro_serialize_fn = bool (*)(void*, size_t);
using retro_unserialize_fn = bool (*)(const void*, size_t);
retro_serialize_size_fn p_retro_serialize_size = nullptr;
retro_serialize_fn p_retro_serialize = nullptr;
retro_unserialize_fn p_retro_unserialize = nullptr;
#undef CORE_FN

GLuint compileShader(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint compiled = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (compiled != GL_TRUE) { glDeleteShader(shader); return 0; }
    return shader;
}

bool initGlRenderer(ANativeWindow* window) {
    eglDisplay = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (eglDisplay == EGL_NO_DISPLAY || !eglInitialize(eglDisplay, nullptr, nullptr)) return false;
    const EGLint configAttrs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE
    };
    EGLConfig config = nullptr;
    EGLint count = 0;
    if (!eglChooseConfig(eglDisplay, configAttrs, &config, 1, &count) || count == 0) return false;
    const EGLint contextAttrs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    eglContext = eglCreateContext(eglDisplay, config, EGL_NO_CONTEXT, contextAttrs);
    eglSurface = eglCreateWindowSurface(eglDisplay, config, window, nullptr);
    if (eglContext == EGL_NO_CONTEXT || eglSurface == EGL_NO_SURFACE ||
        !eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false;

    const char* vertexSource =
        "attribute vec2 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord;"
        "void main(){ gl_Position=vec4(aPosition,0.0,1.0); vTexCoord=aTexCoord; }";
    const char* fragmentSource =
        "precision mediump float; varying vec2 vTexCoord; uniform sampler2D uTexture;"
        "uniform float uScanlineStrength;"
        "void main(){ vec4 c=texture2D(uTexture,vTexCoord);"
        "float line=mod(floor(gl_FragCoord.y),2.0);"
        "float shade=mix(1.0,0.55,line*uScanlineStrength);"
        "gl_FragColor=vec4(c.rgb*shade,c.a); }";
    GLuint vs = compileShader(GL_VERTEX_SHADER, vertexSource);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, fragmentSource);
    if (!vs || !fs) return false;
    crtProgram = glCreateProgram();
    glAttachShader(crtProgram, vs); glAttachShader(crtProgram, fs);
    glBindAttribLocation(crtProgram, 0, "aPosition");
    glBindAttribLocation(crtProgram, 1, "aTexCoord");
    glLinkProgram(crtProgram);
    glDeleteShader(vs); glDeleteShader(fs);
    GLint linked = GL_FALSE;
    glGetProgramiv(crtProgram, GL_LINK_STATUS, &linked);
    if (linked != GL_TRUE) { glDeleteProgram(crtProgram); crtProgram = 0; return false; }
    scanlineUniform = glGetUniformLocation(crtProgram, "uScanlineStrength");
    glGenTextures(1, &frameTexture);
    glBindTexture(GL_TEXTURE_2D, frameTexture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // nativeStart runs on Android's UI thread; release the context so the
    // dedicated emulation thread can acquire it for frame rendering.
    eglMakeCurrent(eglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return true;
}

void destroyGlRenderer() {
    if (eglDisplay != EGL_NO_DISPLAY && eglContext != EGL_NO_CONTEXT && eglSurface != EGL_NO_SURFACE)
        eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);
    if (frameTexture && eglDisplay != EGL_NO_DISPLAY) glDeleteTextures(1, &frameTexture);
    if (crtProgram && eglDisplay != EGL_NO_DISPLAY) glDeleteProgram(crtProgram);
    if (eglDisplay != EGL_NO_DISPLAY && eglContext != EGL_NO_CONTEXT)
        eglMakeCurrent(eglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    frameTexture = 0; crtProgram = 0; scanlineUniform = -1;
    if (eglDisplay != EGL_NO_DISPLAY) {
        if (eglSurface != EGL_NO_SURFACE) eglDestroySurface(eglDisplay, eglSurface);
        if (eglContext != EGL_NO_CONTEXT) eglDestroyContext(eglDisplay, eglContext);
        eglTerminate(eglDisplay);
    }
    eglDisplay = EGL_NO_DISPLAY; eglSurface = EGL_NO_SURFACE; eglContext = EGL_NO_CONTEXT;
    textureWidth = 0; textureHeight = 0;
}

bool renderGlFrame(unsigned width, unsigned height) {
    if (eglDisplay == EGL_NO_DISPLAY || eglSurface == EGL_NO_SURFACE ||
        !eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false;
    const int surfaceWidth = ANativeWindow_getWidth(windowHandle);
    const int surfaceHeight = ANativeWindow_getHeight(windowHandle);
    if (surfaceWidth <= 0 || surfaceHeight <= 0) {
        eglMakeCurrent(eglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        return false;
    }
    const float contentAspect = static_cast<float>(width) / static_cast<float>(height);
    const float surfaceAspect = static_cast<float>(surfaceWidth) / static_cast<float>(surfaceHeight);
    int viewportWidth = surfaceWidth;
    int viewportHeight = surfaceHeight;
    if (surfaceAspect > contentAspect) viewportWidth = static_cast<int>(surfaceHeight * contentAspect);
    else viewportHeight = static_cast<int>(surfaceWidth / contentAspect);
    glViewport((surfaceWidth - viewportWidth) / 2, (surfaceHeight - viewportHeight) / 2,
        viewportWidth, viewportHeight);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);
    glUseProgram(crtProgram);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, frameTexture);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    if (textureWidth != static_cast<int>(width) || textureHeight != static_cast<int>(height)) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, lastFrame.data());
        textureWidth = static_cast<int>(width); textureHeight = static_cast<int>(height);
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, lastFrame.data());
    }
    glUniform1i(glGetUniformLocation(crtProgram, "uTexture"), 0);
    glUniform1f(scanlineUniform, static_cast<float>(crtScanlineStrength.load()) / 100.0f);
    const GLfloat vertices[] = {
        -1.f,-1.f, 0.f,1.f,  1.f,-1.f, 1.f,1.f,
        -1.f, 1.f, 0.f,0.f,  1.f, 1.f, 1.f,0.f
    };
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), vertices);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), vertices + 2);
    glEnableVertexAttribArray(0); glEnableVertexAttribArray(1);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0); glDisableVertexAttribArray(1);
    const EGLBoolean swapped = eglSwapBuffers(eglDisplay, eglSurface);
    // Leave the context unbound between frames so nativeStop can destroy it
    // safely from the lifecycle thread after it has acquired coreMutex.
    eglMakeCurrent(eglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return swapped == EGL_TRUE;
}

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
    if (eglDisplay != EGL_NO_DISPLAY) {
        if (renderGlFrame(width, height)) return;
        destroyGlRenderer();
    }
    ANativeWindow_setBuffersGeometry(windowHandle, width, height, WINDOW_FORMAT_RGBA_8888);
    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(windowHandle, &buffer, nullptr) == 0) {
        auto* dst=static_cast<uint8_t*>(buffer.bits);
        const int strength = crtScanlineStrength.load();
        for (unsigned y=0; y<height; ++y) {
            const uint8_t* srcRow = lastFrame.data()+static_cast<size_t>(y)*width*4;
            uint8_t* dstRow = dst + y*buffer.stride*4;
            memcpy(dstRow, srcRow, width*4);
            if ((y & 1U) != 0U && strength > 0) {
                const int factor = 100 - (strength * 45 / 100);
                for (unsigned x=0; x<width; ++x) {
                    dstRow[x*4] = static_cast<uint8_t>(dstRow[x*4] * factor / 100);
                    dstRow[x*4+1] = static_cast<uint8_t>(dstRow[x*4+1] * factor / 100);
                    dstRow[x*4+2] = static_cast<uint8_t>(dstRow[x*4+2] * factor / 100);
                }
            }
        }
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
    if (port >= 4) return 0;
    if (device == RETRO_DEVICE_JOYPAD) {
        if (index) return 0;
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
            uint16_t mask = 0;
            for (unsigned button = 0; button <= RETRO_DEVICE_ID_JOYPAD_R3; ++button)
                if (buttons[port][button].load()) mask |= static_cast<uint16_t>(1U << button);
            return static_cast<int16_t>(mask);
        }
        if (id > RETRO_DEVICE_ID_JOYPAD_R3) return 0;
        return buttons[port][id].load() ? 1 : 0;
    }
    if (device == RETRO_DEVICE_ANALOG && index < 2 && id < 2)
        return analogAxes[port][index][id].load();
    if (device == RETRO_DEVICE_POINTER && index == 0) {
        if (id == RETRO_DEVICE_ID_POINTER_X) return pointerAxes[port][0].load();
        if (id == RETRO_DEVICE_ID_POINTER_Y) return pointerAxes[port][1].load();
        if (id == RETRO_DEVICE_ID_POINTER_PRESSED) return pointerPressed[port].load() ? 1 : 0;
    }
    return 0;
}

void coreLog(enum retro_log_level level, const char* format, ...) {
    if (!format) return;
    int priority = ANDROID_LOG_DEBUG;
    if (level == RETRO_LOG_ERROR) priority = ANDROID_LOG_ERROR;
    else if (level == RETRO_LOG_WARN) priority = ANDROID_LOG_WARN;
    else if (level == RETRO_LOG_INFO) priority = ANDROID_LOG_INFO;
    char message[1024];
    va_list args;
    va_start(args, format);
    vsnprintf(message, sizeof(message), format, args);
    va_end(args);
    __android_log_print(priority, LOG_TAG, "%s", message);
}

std::string optionDefault(const char* raw) {
    if (!raw) return {};
    const std::string definition(raw);
    const size_t separator = definition.find(';');
    if (separator == std::string::npos) return {};
    const size_t start = definition.find_first_not_of(" \\t", separator + 1);
    if (start == std::string::npos) return {};
    const size_t end = definition.find('|', start);
    return definition.substr(start, end == std::string::npos ? std::string::npos : end - start);
}

template<typename Definition>
void registerCoreOptions(const Definition* definitions) {
    if (!definitions) return;
    for (size_t i = 0; definitions[i].key && i < 4096; ++i) {
        const char* key = definitions[i].key;
        const char* value = definitions[i].default_value;
        if (key && value) coreOptions[key] = value;
    }
}

bool environment_cb(unsigned cmd, void* data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            if (!data) return false;
            *static_cast<bool*>(data)=true; return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            if (!data) return false;
            *static_cast<unsigned*>(data) = 2;
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES:
            if (!data) return false;
            *static_cast<uint64_t*>(data) =
                (1ULL << RETRO_DEVICE_JOYPAD) | (1ULL << RETRO_DEVICE_ANALOG);
            return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE:
            if (!data) return false;
            *static_cast<retro_language*>(data) = RETRO_LANGUAGE_ENGLISH;
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            if (!data) return false;
            static_cast<retro_log_callback*>(data)->log = coreLog;
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            registerCoreOptions(static_cast<retro_core_option_definition*>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: {
            if (!data) return true;
            const auto* intl = static_cast<retro_core_options_intl*>(data);
            registerCoreOptions(intl->us ? intl->us : intl->local);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2: {
            if (!data) return true;
            const auto* options = static_cast<retro_core_options_v2*>(data);
            registerCoreOptions(options->definitions);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
            if (!data) return true;
            const auto* intl = static_cast<retro_core_options_v2_intl*>(data);
            const auto* options = intl->us ? intl->us : intl->local;
            if (options) registerCoreOptions(options->definitions);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            if (!data) return false;
            auto* variables = static_cast<retro_variable*>(data);
            for (size_t i = 0; variables[i].key && i < 4096; ++i) {
                const std::string key(variables[i].key);
                if (coreOptions.find(key) == coreOptions.end())
                    coreOptions[key] = optionDefault(variables[i].value);
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            if (!data) return false;
            auto* variable = static_cast<retro_variable*>(data);
            if (!variable->key) { variable->value = nullptr; return false; }
            const auto found = coreOptions.find(variable->key);
            if (found == coreOptions.end()) { variable->value = nullptr; return false; }
            variable->value = found->second.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            if (!data) return false;
            *static_cast<bool*>(data) = false;
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
            return true;
        case RETRO_ENVIRONMENT_SET_VARIABLE: {
            if (!data) return false;
            const auto* variable = static_cast<const retro_variable*>(data);
            if (!variable->key || !variable->value) return false;
            const auto found = coreOptions.find(variable->key);
            if (found == coreOptions.end()) return false;
            found->second = variable->value;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH:
            if (!data) return false;
            *static_cast<const char**>(data) = coreLibraryPath.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
            if (!data) return false;
            *static_cast<const char**>(data) = systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            if (!data) return false;
            const auto requested=*static_cast<retro_pixel_format*>(data);
            if (requested != RETRO_PIXEL_FORMAT_0RGB1555 &&
                requested != RETRO_PIXEL_FORMAT_RGB565 &&
                requested != RETRO_PIXEL_FORMAT_XRGB8888) return false;
            pixelFormat=requested; return true;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            if (!data) return false;
            *static_cast<const char**>(data)=systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            if (!data) return false;
            *static_cast<const char**>(data)=saveDir.c_str(); return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            return data != nullptr;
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
    const std::string temporary = path + ".tmp";
    {
        std::ofstream out(temporary, std::ios::binary | std::ios::trunc);
        if (!out) return;
        out.write(static_cast<const char*>(memory), static_cast<std::streamsize>(size));
        if (!out.good()) { out.close(); std::remove(temporary.c_str()); return; }
    }
    if (std::rename(temporary.c_str(), path.c_str()) != 0)
        std::remove(temporary.c_str());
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
    destroyGlRenderer();
    if (windowHandle) { ANativeWindow_release(windowHandle); windowHandle = nullptr; }
    if (engineObject) { env->DeleteGlobalRef(engineObject); engineObject = nullptr; }
    audioSamplesMethod = nullptr;
    audioInitMethod = nullptr;
    audioStopMethod = nullptr;
    javaVm = nullptr;
    coreLibraryPath.clear();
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
    p_retro_reset = nullptr;
    p_retro_get_memory_data = nullptr;
    p_retro_get_memory_size = nullptr;
    p_retro_serialize_size = nullptr;
    p_retro_serialize = nullptr;
    p_retro_unserialize = nullptr;
    frameIntervalMillis.store(16);
    pendingAudioSamples.clear();
    coreOptions.clear();
    pixelFormat = RETRO_PIXEL_FORMAT_0RGB1555;
    for (int port = 0; port < 4; ++port) {
        for (int button = 0; button <= RETRO_DEVICE_ID_JOYPAD_R3; ++button)
            buttons[port][button].store(false);
        for (int stick = 0; stick < 2; ++stick)
            for (int axis = 0; axis < 2; ++axis) analogAxes[port][stick][axis].store(0);
    }
}

} // namespace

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
    std::string core(c), rom(r), sram(s); systemDir=sys; saveDir=sav; coreLibraryPath=core;
    env->ReleaseStringUTFChars(corePath,c); env->ReleaseStringUTFChars(romPath,r);
    env->ReleaseStringUTFChars(sramPath,s); env->ReleaseStringUTFChars(systemPath,sys);
    env->ReleaseStringUTFChars(savePath,sav);

    env->GetJavaVM(&javaVm);
    engineObject=env->NewGlobalRef(thiz);
    pixelFormat = RETRO_PIXEL_FORMAT_0RGB1555;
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
    // Use ANativeWindow software rendering on the emulation thread. EGL contexts
    // are thread-bound; creating one during nativeStart on the UI thread and
    // using it from the frame thread can leave the game surface permanently blank.
    // drawFrame's software path also applies the configured CRT scanlines.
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
        loadSymbol(p_retro_reset,"retro_reset") &&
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
    // Serialization is optional in libretro; cores without it still run, but cannot save states.
    p_retro_serialize_size = reinterpret_cast<retro_serialize_size_fn>(dlsym(coreHandle, "retro_serialize_size"));
    p_retro_serialize = reinterpret_cast<retro_serialize_fn>(dlsym(coreHandle, "retro_serialize"));
    p_retro_unserialize = reinterpret_cast<retro_unserialize_fn>(dlsym(coreHandle, "retro_unserialize"));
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
    in.seekg(0, std::ios::end);
    const std::streamoff romSize = in.tellg();
    if (romSize <= 0 || romSize > 512LL * 1024LL * 1024LL) {
        releaseSession(env);
        return env->NewStringUTF("ROM is empty or exceeds the 512 MiB staging limit.");
    }
    in.seekg(0, std::ios::beg);
    std::vector<uint8_t> bytes(static_cast<size_t>(romSize));
    in.read(reinterpret_cast<char*>(bytes.data()), romSize);
    if (!in) {
        releaseSession(env);
        return env->NewStringUTF("Could not read the complete staged ROM.");
    }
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
Java_tv_nasarcade_LibretroEngine_nativeSetButton(JNIEnv*, jobject, jint port, jint id, jboolean down) {
    if (port>=0 && port<4 && id>=0 && id<=RETRO_DEVICE_ID_JOYPAD_R3)
        buttons[port][id].store(down == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeSetAnalog(JNIEnv*, jobject, jint port, jint stick, jint axis, jint value) {
    if (port >= 0 && port < 4 && stick >= 0 && stick < 2 && axis >= 0 && axis < 2)
        analogAxes[port][stick][axis].store(static_cast<int16_t>(std::max(-32767, std::min(32767, static_cast<int>(value)))));
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeSetPointer(JNIEnv*, jobject, jint port, jint x, jint y, jboolean pressed) {
    if (port >= 0 && port < 4) {
        pointerAxes[port][0].store(static_cast<int16_t>(std::max(-32768, std::min(32767, static_cast<int>(x)))));
        pointerAxes[port][1].store(static_cast<int16_t>(std::max(-32768, std::min(32767, static_cast<int>(y)))));
        pointerPressed[port].store(pressed == JNI_TRUE);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeSetCrtScanlines(JNIEnv*, jobject, jint strength) {
    crtScanlineStrength.store(std::max(0, std::min(100, static_cast<int>(strength))));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_tv_nasarcade_LibretroEngine_nativeSaveState(JNIEnv* env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(coreMutex);
    if (!coreHandle || !p_retro_serialize_size || !p_retro_serialize) return JNI_FALSE;
    const size_t size = p_retro_serialize_size();
    if (!size || size > 128 * 1024 * 1024) return JNI_FALSE;
    std::vector<uint8_t> state(size);
    if (!p_retro_serialize(state.data(), state.size())) return JNI_FALSE;
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (!raw) return JNI_FALSE;
    const std::string target(raw);
    env->ReleaseStringUTFChars(path, raw);
    const std::string temporary = target + ".tmp";
    {
        std::ofstream out(temporary, std::ios::binary | std::ios::trunc);
        if (!out) return JNI_FALSE;
        out.write(reinterpret_cast<const char*>(state.data()), static_cast<std::streamsize>(state.size()));
        if (!out.good()) { out.close(); std::remove(temporary.c_str()); return JNI_FALSE; }
    }
    if (std::rename(temporary.c_str(), target.c_str()) != 0) {
        std::remove(temporary.c_str());
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_tv_nasarcade_LibretroEngine_nativeLoadState(JNIEnv* env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(coreMutex);
    if (!coreHandle || !p_retro_serialize_size || !p_retro_unserialize) return JNI_FALSE;
    const size_t expected = p_retro_serialize_size();
    if (!expected || expected > 128 * 1024 * 1024) return JNI_FALSE;
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (!raw) return JNI_FALSE;
    std::ifstream in(raw, std::ios::binary);
    env->ReleaseStringUTFChars(path, raw);
    if (!in) return JNI_FALSE;
    in.seekg(0, std::ios::end);
    const std::streamoff fileSize = in.tellg();
    if (fileSize < 0 || static_cast<size_t>(fileSize) != expected) return JNI_FALSE;
    in.seekg(0, std::ios::beg);
    std::vector<uint8_t> state(expected);
    in.read(reinterpret_cast<char*>(state.data()), static_cast<std::streamsize>(expected));
    if (!in) return JNI_FALSE;
    return p_retro_unserialize(state.data(), state.size()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_tv_nasarcade_LibretroEngine_nativeReset(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(coreMutex);
    if (!coreHandle || !gameLoaded || !p_retro_reset) return JNI_FALSE;
    p_retro_reset();
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_tv_nasarcade_LibretroEngine_nativeStop(JNIEnv* env, jobject, jstring saveFile) {
    std::lock_guard<std::mutex> lock(coreMutex);
    flushPendingAudio();
    if (engineObject && audioStopMethod) env->CallVoidMethod(engineObject,audioStopMethod);
    if (coreHandle) {
        const char* p=env->GetStringUTFChars(saveFile,nullptr);
        if (p) { saveSram(p); env->ReleaseStringUTFChars(saveFile,p); }
    }
    releaseSession(env);
}
