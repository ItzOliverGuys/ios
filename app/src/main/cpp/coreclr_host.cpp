#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

constexpr const char* kLogTag = "PocketHosterCoreCLR";

// Official CoreCLR hosting ABI (coreclrhost.h)
using CoreClrInitializeFn = int (*)(
    const char* exePath,
    const char* appDomainFriendlyName,
    int propertyCount,
    const char** propertyKeys,
    const char** propertyValues,
    void** hostHandle,
    unsigned int* domainId);

using CoreClrExecuteAssemblyFn = int (*)(
    void* hostHandle,
    unsigned int domainId,
    int argc,
    const char** argv,
    const char* managedAssemblyPath,
    unsigned int* exitCode);

using CoreClrShutdown2Fn = int (*)(
    void* hostHandle,
    unsigned int domainId,
    int* latchedExitCode);

std::atomic<int> g_stdinWriteFd{-1};
std::mutex g_stdinMutex;
JavaVM* g_javaVm = nullptr;

// Replaces invalid UTF-8 sequences or embedded NULs so JNI NewStringUTF never aborts ART.
std::string sanitizeUtf8(const std::string& input) {
    std::string out;
    out.reserve(input.size());
    size_t i = 0;
    const size_t n = input.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(input[i]);
        if (c == 0) {
            i++;
            continue;
        }
        if (c < 0x80) {
            out.push_back(static_cast<char>(c));
            i++;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < n) {
            unsigned char c1 = static_cast<unsigned char>(input[i + 1]);
            if ((c1 & 0xC0) == 0x80 && c >= 0xC2) {
                out.push_back(static_cast<char>(c));
                out.push_back(static_cast<char>(c1));
                i += 2;
            } else {
                out.push_back('?');
                i++;
            }
        } else if ((c & 0xF0) == 0xE0 && i + 2 < n) {
            unsigned char c1 = static_cast<unsigned char>(input[i + 1]);
            unsigned char c2 = static_cast<unsigned char>(input[i + 2]);
            if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80) {
                out.push_back(static_cast<char>(c));
                out.push_back(static_cast<char>(c1));
                out.push_back(static_cast<char>(c2));
                i += 3;
            } else {
                out.push_back('?');
                i++;
            }
        } else if ((c & 0xF8) == 0xF0 && i + 3 < n) {
            unsigned char c1 = static_cast<unsigned char>(input[i + 1]);
            unsigned char c2 = static_cast<unsigned char>(input[i + 2]);
            unsigned char c3 = static_cast<unsigned char>(input[i + 3]);
            if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80 && (c3 & 0xC0) == 0x80 && c <= 0xF4) {
                out.push_back(static_cast<char>(c));
                out.push_back(static_cast<char>(c1));
                out.push_back(static_cast<char>(c2));
                out.push_back(static_cast<char>(c3));
                i += 4;
            } else {
                out.push_back('?');
                i++;
            }
        } else {
            out.push_back('?');
            i++;
        }
    }
    return out;
}

std::string jstringToStd(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<std::string> jstringArrayToVector(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> result;
    if (array == nullptr) return result;
    jsize len = env->GetArrayLength(array);
    result.reserve(static_cast<size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        result.push_back(jstringToStd(env, item));
        if (item != nullptr) env->DeleteLocalRef(item);
    }
    return result;
}

void emitCallbackLine(JNIEnv* env, jobject callback, jmethodID method, const std::string& raw, bool isError) {
    if (env == nullptr || callback == nullptr || method == nullptr) return;
    std::string clean = sanitizeUtf8(raw);
    __android_log_print(
        isError ? ANDROID_LOG_WARN : ANDROID_LOG_INFO,
        kLogTag,
        "%s",
        clean.c_str());

    jstring jline = env->NewStringUTF(clean.c_str());
    if (jline == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return;
    }
    env->CallVoidMethod(callback, method, jline, static_cast<jboolean>(isError ? JNI_TRUE : JNI_FALSE));
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(jline);
}

void pumpPipeToCallback(int readFd, jobject globalCallback, jmethodID callbackMethod, bool isError) {
    JNIEnv* env = nullptr;
    bool attached = false;
    if (g_javaVm != nullptr) {
        jint status = g_javaVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
            if (g_javaVm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
                attached = true;
            } else {
                env = nullptr;
            }
        }
    }

    char buffer[2048];
    std::string pending;
    pending.reserve(512);

    while (true) {
        ssize_t count = read(readFd, buffer, sizeof(buffer));
        if (count < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (count == 0) break;

        for (ssize_t i = 0; i < count; ++i) {
            char ch = buffer[i];
            if (ch == '\n' || ch == '\r') {
                if (!pending.empty()) {
                    emitCallbackLine(env, globalCallback, callbackMethod, pending, isError);
                    pending.clear();
                }
            } else {
                pending.push_back(ch);
                if (pending.size() >= 4096) {
                    emitCallbackLine(env, globalCallback, callbackMethod, pending, isError);
                    pending.clear();
                }
            }
        }
    }

    if (!pending.empty()) {
        emitCallbackLine(env, globalCallback, callbackMethod, pending, isError);
    }

    close(readFd);

    if (attached && g_javaVm != nullptr) {
        g_javaVm->DetachCurrentThread();
    }
}

void closeStdinLocked() {
    int fd = g_stdinWriteFd.exchange(-1);
    if (fd >= 0) {
        close(fd);
    }
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_javaVm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_tml_pockethoster_runtime_CoreClrNativeHost_nativeProbeRuntime(
    JNIEnv* env,
    jclass,
    jstring nativeLibDirJ) {
    std::string nativeLibDir = jstringToStd(env, nativeLibDirJ);
    std::string coreClrPath = nativeLibDir + "/libcoreclr.so";

    if (access(coreClrPath.c_str(), R_OK) != 0) {
        std::string msg = "libcoreclr.so not found at " + coreClrPath;
        return env->NewStringUTF(msg.c_str());
    }

    dlerror();
    void* handle = dlopen(coreClrPath.c_str(), RTLD_LAZY | RTLD_LOCAL);
    if (handle == nullptr) {
        const char* err = dlerror();
        std::string msg = std::string("dlopen(libcoreclr.so) failed: ") + (err ? err : "unknown error");
        return env->NewStringUTF(msg.c_str());
    }

    auto initFn = reinterpret_cast<CoreClrInitializeFn>(dlsym(handle, "coreclr_initialize"));
    auto execFn = reinterpret_cast<CoreClrExecuteAssemblyFn>(dlsym(handle, "coreclr_execute_assembly"));
    auto shutFn = reinterpret_cast<CoreClrShutdown2Fn>(dlsym(handle, "coreclr_shutdown_2"));

    if (initFn == nullptr || execFn == nullptr || shutFn == nullptr) {
        return env->NewStringUTF("libcoreclr.so is missing required coreclr_* hosting exports");
    }

    return nullptr;  // null == verified OK
}

extern "C" JNIEXPORT jint JNICALL
Java_com_tml_pockethoster_runtime_CoreClrNativeHost_nativeRunAssembly(
    JNIEnv* env,
    jclass,
    jstring nativeLibDirJ,
    jstring workingDirJ,
    jstring assemblyPathJ,
    jobjectArray argsJ,
    jobjectArray propKeysJ,
    jobjectArray propValuesJ,
    jobjectArray envKeysJ,
    jobjectArray envValuesJ,
    jobject callback) {
    std::string nativeLibDir = jstringToStd(env, nativeLibDirJ);
    std::string workingDir = jstringToStd(env, workingDirJ);
    std::string assemblyPath = jstringToStd(env, assemblyPathJ);
    std::vector<std::string> args = jstringArrayToVector(env, argsJ);
    std::vector<std::string> propKeys = jstringArrayToVector(env, propKeysJ);
    std::vector<std::string> propValues = jstringArrayToVector(env, propValuesJ);
    std::vector<std::string> envKeys = jstringArrayToVector(env, envKeysJ);
    std::vector<std::string> envValues = jstringArrayToVector(env, envValuesJ);

    jobject globalCallback = callback ? env->NewGlobalRef(callback) : nullptr;
    jmethodID callbackMethod = nullptr;
    if (globalCallback != nullptr) {
        jclass cbClass = env->GetObjectClass(globalCallback);
        if (cbClass != nullptr) {
            callbackMethod = env->GetMethodID(cbClass, "onOutputLine", "(Ljava/lang/String;Z)V");
            env->DeleteLocalRef(cbClass);
        }
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            callbackMethod = nullptr;
        }
    }

    auto logDirect = [&](const std::string& msg, bool isErr) {
        emitCallbackLine(env, globalCallback, callbackMethod, msg, isErr);
    };

    if (propKeys.size() != propValues.size() || envKeys.size() != envValues.size()) {
        logDirect("[CoreCLR] Mismatched property or environment key/value array sizes.", true);
        if (globalCallback != nullptr) env->DeleteGlobalRef(globalCallback);
        return -10;
    }

    // Apply requested environment variables before loading CoreCLR
    for (size_t i = 0; i < envKeys.size(); ++i) {
        setenv(envKeys[i].c_str(), envValues[i].c_str(), 1);
    }

    if (!workingDir.empty() && chdir(workingDir.c_str()) != 0) {
        logDirect("[CoreCLR] Failed to chdir to working directory: " + workingDir, true);
    }

    // Load libcoreclr.so from Android nativeLibraryDir
    std::string coreClrPath = nativeLibDir + "/libcoreclr.so";
    dlerror();
    void* coreClrHandle = dlopen(coreClrPath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (coreClrHandle == nullptr) {
        const char* err = dlerror();
        logDirect(std::string("[CoreCLR] dlopen failed: ") + (err ? err : "unknown"), true);
        if (globalCallback != nullptr) env->DeleteGlobalRef(globalCallback);
        return -11;
    }

    auto initFn = reinterpret_cast<CoreClrInitializeFn>(dlsym(coreClrHandle, "coreclr_initialize"));
    auto execFn = reinterpret_cast<CoreClrExecuteAssemblyFn>(dlsym(coreClrHandle, "coreclr_execute_assembly"));
    auto shutFn = reinterpret_cast<CoreClrShutdown2Fn>(dlsym(coreClrHandle, "coreclr_shutdown_2"));

    if (initFn == nullptr || execFn == nullptr || shutFn == nullptr) {
        logDirect("[CoreCLR] Required hosting symbols not found in libcoreclr.so.", true);
        if (globalCallback != nullptr) env->DeleteGlobalRef(globalCallback);
        return -12;
    }

    // Redirect stdin/stdout/stderr so managed Console.ReadLine / WriteLine flows to the app
    int stdinPipe[2] = {-1, -1};
    int stdoutPipe[2] = {-1, -1};
    int stderrPipe[2] = {-1, -1};

    if (pipe(stdinPipe) != 0 || pipe(stdoutPipe) != 0 || pipe(stderrPipe) != 0) {
        logDirect("[CoreCLR] Failed to create stdio pipes.", true);
        if (stdinPipe[0] >= 0) close(stdinPipe[0]);
        if (stdinPipe[1] >= 0) close(stdinPipe[1]);
        if (stdoutPipe[0] >= 0) close(stdoutPipe[0]);
        if (stdoutPipe[1] >= 0) close(stdoutPipe[1]);
        if (stderrPipe[0] >= 0) close(stderrPipe[0]);
        if (stderrPipe[1] >= 0) close(stderrPipe[1]);
        if (globalCallback != nullptr) env->DeleteGlobalRef(globalCallback);
        return -13;
    }

    int savedStdin = dup(STDIN_FILENO);
    int savedStdout = dup(STDOUT_FILENO);
    int savedStderr = dup(STDERR_FILENO);

    dup2(stdinPipe[0], STDIN_FILENO);
    dup2(stdoutPipe[1], STDOUT_FILENO);
    dup2(stderrPipe[1], STDERR_FILENO);

    close(stdinPipe[0]);
    close(stdoutPipe[1]);
    close(stderrPipe[1]);

    setvbuf(stdout, nullptr, _IONBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);

    {
        std::lock_guard<std::mutex> lock(g_stdinMutex);
        closeStdinLocked();
        g_stdinWriteFd.store(stdinPipe[1]);
    }

    std::thread stdoutThread(pumpPipeToCallback, stdoutPipe[0], globalCallback, callbackMethod, false);
    std::thread stderrThread(pumpPipeToCallback, stderrPipe[0], globalCallback, callbackMethod, true);

    std::vector<const char*> keyPtrs;
    std::vector<const char*> valPtrs;
    keyPtrs.reserve(propKeys.size());
    valPtrs.reserve(propValues.size());
    for (size_t i = 0; i < propKeys.size(); ++i) {
        keyPtrs.push_back(propKeys[i].c_str());
        valPtrs.push_back(propValues[i].c_str());
    }

    std::vector<const char*> argPtrs;
    argPtrs.reserve(args.size());
    for (const auto& a : args) {
        argPtrs.push_back(a.c_str());
    }

    void* hostHandle = nullptr;
    unsigned int domainId = 0;
    int finalExitCode = 0;

    int hr = initFn(
        assemblyPath.c_str(),
        "tMLPocketHosterServer",
        static_cast<int>(keyPtrs.size()),
        keyPtrs.empty() ? nullptr : keyPtrs.data(),
        valPtrs.empty() ? nullptr : valPtrs.data(),
        &hostHandle,
        &domainId);

    if (hr < 0) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "[CoreCLR] coreclr_initialize failed with HRESULT 0x%08x", static_cast<unsigned int>(hr));
        logDirect(buf, true);
        finalExitCode = hr;
    } else {
        unsigned int managedExit = 0;
        hr = execFn(
            hostHandle,
            domainId,
            static_cast<int>(argPtrs.size()),
            argPtrs.empty() ? nullptr : argPtrs.data(),
            assemblyPath.c_str(),
            &managedExit);

        if (hr < 0) {
            char buf[128];
            std::snprintf(buf, sizeof(buf), "[CoreCLR] coreclr_execute_assembly failed with HRESULT 0x%08x", static_cast<unsigned int>(hr));
            logDirect(buf, true);
            finalExitCode = hr;
        } else {
            finalExitCode = static_cast<int>(managedExit);
        }

        int latchedExit = 0;
        shutFn(hostHandle, domainId, &latchedExit);
    }

    fflush(stdout);
    fflush(stderr);

    {
        std::lock_guard<std::mutex> lock(g_stdinMutex);
        closeStdinLocked();
    }

    if (savedStdin >= 0) {
        dup2(savedStdin, STDIN_FILENO);
        close(savedStdin);
    }
    if (savedStdout >= 0) {
        dup2(savedStdout, STDOUT_FILENO);
        close(savedStdout);
    }
    if (savedStderr >= 0) {
        dup2(savedStderr, STDERR_FILENO);
        close(savedStderr);
    }

    if (stdoutThread.joinable()) stdoutThread.join();
    if (stderrThread.joinable()) stderrThread.join();

    if (globalCallback != nullptr) {
        env->DeleteGlobalRef(globalCallback);
    }

    return static_cast<jint>(finalExitCode);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_tml_pockethoster_runtime_CoreClrNativeHost_nativeWriteStdinLine(
    JNIEnv* env,
    jclass,
    jstring lineJ) {
    std::string line = jstringToStd(env, lineJ);
    line.push_back('\n');

    std::lock_guard<std::mutex> lock(g_stdinMutex);
    int fd = g_stdinWriteFd.load();
    if (fd < 0) return JNI_FALSE;

    const char* ptr = line.data();
    size_t remaining = line.size();
    while (remaining > 0) {
        ssize_t written = write(fd, ptr, remaining);
        if (written < 0) {
            if (errno == EINTR) continue;
            return JNI_FALSE;
        }
        ptr += written;
        remaining -= static_cast<size_t>(written);
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_tml_pockethoster_runtime_CoreClrNativeHost_nativeCloseStdin(
    JNIEnv*,
    jclass) {
    std::lock_guard<std::mutex> lock(g_stdinMutex);
    closeStdinLocked();
}
