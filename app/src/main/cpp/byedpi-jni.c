#define _POSIX_C_SOURCE 200809L
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "byedpi/error.h"
#include "main.h"

extern int server_fd;
static pthread_mutex_t proxy_mutex = PTHREAD_MUTEX_INITIALIZER;
static int proxy_started;
static int proxy_running;

static JavaVM *g_jvm = NULL;
static jclass g_logger_cls = NULL;
static jmethodID g_log_method = NULL;
static int g_stdio_pipe[2] = {-1, -1};
static int g_stdio_started = 0;

static void emit_java_log(const char *msg) {
    if (!g_jvm || !g_logger_cls || !g_log_method || !msg || !msg[0]) {
        return;
    }
    JNIEnv *env = NULL;
    int need_detach = 0;
    jint status = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        if ((*g_jvm)->AttachCurrentThread(g_jvm, &env, NULL) != JNI_OK) {
            return;
        }
        need_detach = 1;
    } else if (status != JNI_OK) {
        return;
    }

    jstring jmsg = (*env)->NewStringUTF(env, msg);
    if (jmsg) {
        (*env)->CallStaticVoidMethod(env, g_logger_cls, g_log_method, jmsg);
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        (*env)->DeleteLocalRef(env, jmsg);
    }

    if (need_detach) {
        (*g_jvm)->DetachCurrentThread(g_jvm);
    }
}

void byedpi_android_log(int prio, const char *fmt, ...) {
    va_list ap1;
    va_list ap2;
    va_start(ap1, fmt);
    va_copy(ap2, ap1);
    __android_log_vprint(prio, "proxy", fmt, ap1);
    va_end(ap1);

    char buf[1024];
    vsnprintf(buf, sizeof(buf), fmt, ap2);
    va_end(ap2);
    emit_java_log(buf);
}

static void *stdio_reader_thread(void *arg) {
    (void)arg;
    char buf[1024];
    FILE *stream = fdopen(g_stdio_pipe[0], "r");
    if (!stream) {
        return NULL;
    }
    while (fgets(buf, sizeof(buf), stream) != NULL) {
        size_t len = strlen(buf);
        while (len > 0 && (buf[len - 1] == '\n' || buf[len - 1] == '\r')) {
            buf[--len] = '\0';
        }
        if (len > 0) {
            __android_log_write(ANDROID_LOG_DEBUG, "proxy-stdio", buf);
            emit_java_log(buf);
        }
    }
    fclose(stream);
    return NULL;
}

static void ensure_stdio_redirect(void) {
    pthread_mutex_lock(&proxy_mutex);
    if (!g_stdio_started) {
        if (pipe(g_stdio_pipe) == 0) {
            setvbuf(stdout, NULL, _IOLBF, 0);
            setvbuf(stderr, NULL, _IONBF, 0);
            dup2(g_stdio_pipe[1], STDOUT_FILENO);
            dup2(g_stdio_pipe[1], STDERR_FILENO);
            pthread_t tid;
            if (pthread_create(&tid, NULL, stdio_reader_thread, NULL) == 0) {
                pthread_detach(tid);
            }
        }
        g_stdio_started = 1;
    }
    pthread_mutex_unlock(&proxy_mutex);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_jvm = vm;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK) {
        jclass local = (*env)->FindClass(env, "com/github/kr328/clash/warp/AppLogger");
        if (local) {
            g_logger_cls = (jclass)(*env)->NewGlobalRef(env, local);
            g_log_method = (*env)->GetStaticMethodID(env, g_logger_cls, "logNativeByeDpi", "(Ljava/lang/String;)V");
            (*env)->DeleteLocalRef(env, local);
        } else if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    }
    ensure_stdio_redirect();
    return JNI_VERSION_1_6;
}

int __wrap_daemon(__attribute__((unused)) int nochdir, __attribute__((unused)) int noclose) {
    LOG(LOG_S, "daemon mode is not supported in the native worker");
    errno = EPERM;
    return -1;
}

JNIEXPORT jint JNICALL
Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStartProxy(JNIEnv *env, __attribute__((unused)) jobject thiz, jobjectArray args) {
    ensure_stdio_redirect();

    pthread_mutex_lock(&proxy_mutex);
    if (proxy_started) {
        pthread_mutex_unlock(&proxy_mutex);
        LOG(LOG_S, "proxy process already used");
        return -1;
    }
    proxy_started = 1;
    pthread_mutex_unlock(&proxy_mutex);

    int argc = (*env)->GetArrayLength(env, args);
    char **argv = calloc(argc + 1, sizeof(char *));
    int result = -1;
    if (!argv) {
        return result;
    }

    for (int i = 0; i < argc; i++) {
        jstring arg = (jstring) (*env)->GetObjectArrayElement(env, args, i);
        if (!arg) {
            goto cleanup;
        }

        const char *arg_str = (*env)->GetStringUTFChars(env, arg, NULL);
        if (arg_str) {
            argv[i] = strdup(arg_str);
            (*env)->ReleaseStringUTFChars(env, arg, arg_str);
        }
        (*env)->DeleteLocalRef(env, arg);
        if (!argv[i]) {
            goto cleanup;
        }
    }

    LOG(LOG_S, "starting proxy with %d args", argc);
    pthread_mutex_lock(&proxy_mutex);
    server_fd = -1;
    proxy_running = 1;
    pthread_mutex_unlock(&proxy_mutex);

    result = main(argc, argv);

    pthread_mutex_lock(&proxy_mutex);
    proxy_running = 0;
    pthread_mutex_unlock(&proxy_mutex);
    LOG(LOG_S, "proxy return code %d", result);

cleanup:
    for (int i = 0; i < argc; i++) free(argv[i]);
    free(argv);
    return result;
}

JNIEXPORT jint JNICALL
Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStopProxy(__attribute__((unused)) JNIEnv *env, __attribute__((unused)) jobject thiz) {
    LOG(LOG_S, "send shutdown to proxy");
    pthread_mutex_lock(&proxy_mutex);
    int result = proxy_running && server_fd >= 0 ? shutdown(server_fd, SHUT_RDWR) : -1;
    pthread_mutex_unlock(&proxy_mutex);
    return result;
}
