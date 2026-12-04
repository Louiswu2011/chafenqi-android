//
// Created by Louis Wu on 2023/10/28.
//

#include "tun2http.h"

JavaVM *jvm = NULL;
int pipefds[2] = {-1, -1};
pthread_t thread_id = 0;
int has_thread = 0;
volatile sig_atomic_t stop_requested = 0;
pthread_mutex_t lock;
pthread_mutex_t thread_lock;
static int lock_initialized = 0;
static int thread_lock_initialized = 0;
int loglevel = ANDROID_LOG_WARN;

extern int max_tun_msg;
extern struct ng_session *ng_session;

static void close_pipes(void) {
    for (int i = 0; i < 2; i++) {
        if (pipefds[i] >= 0) {
            if (close(pipefds[i]))
                log_android(ANDROID_LOG_ERROR, "Close pipe error %d: %s", errno, strerror(errno));
            pipefds[i] = -1;
        }
    }
}

static void drain_stop_pipe(void) {
    if (pipefds[0] < 0)
        return;

    uint8_t drain_buf[16];
    for (;;) {
        ssize_t n = read(pipefds[0], drain_buf, sizeof(drain_buf));
        if (n > 0)
            continue;
        if (n < 0 && errno == EINTR)
            continue;
        break;
    }
}

static void stop_native_locked(void) {
    if (!has_thread) {
        stop_requested = 0;
        clear();
        return;
    }

    pthread_t t = thread_id;
    stop_requested = 1;
    log_android(ANDROID_LOG_WARN, "Write pipe thread %lx", (unsigned long) t);
    if (pipefds[1] >= 0) {
        if (write(pipefds[1], "x", 1) < 0 && errno != EAGAIN && errno != EWOULDBLOCK)
            log_android(ANDROID_LOG_WARN, "Write pipe error %d: %s", errno, strerror(errno));
    }

    log_android(ANDROID_LOG_WARN, "Join thread %lx", (unsigned long) t);
    int err = pthread_join(t, NULL);
    if (err != 0)
        log_android(ANDROID_LOG_WARN, "pthread_join error %d: %s", err, strerror(err));

    clear();
    has_thread = 0;
    thread_id = 0;
    stop_requested = 0;
    log_android(ANDROID_LOG_WARN, "Stopped thread %lx", (unsigned long) t);
}

// JNI

jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    log_android(ANDROID_LOG_INFO, "JNI load");

    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        log_android(ANDROID_LOG_INFO, "JNI load GetEnv failed");
        return -1;
    }

    // Raise file number limit to maximum
    struct rlimit rlim;
    if (getrlimit(RLIMIT_NOFILE, &rlim))
        log_android(ANDROID_LOG_WARN, "getrlimit error %d: %s", errno, strerror(errno));
    else {
        rlim_t soft = rlim.rlim_cur;
        rlim.rlim_cur = rlim.rlim_max;
        if (setrlimit(RLIMIT_NOFILE, &rlim))
            log_android(ANDROID_LOG_WARN, "setrlimit error %d: %s", errno, strerror(errno));
        else
            log_android(ANDROID_LOG_WARN, "raised file limit from %d to %d", soft, rlim.rlim_cur);
    }

    return JNI_VERSION_1_6;
}

void JNI_OnUnload(JavaVM *vm, void *reserved) {
    log_android(ANDROID_LOG_INFO, "JNI unload");

    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK)
        log_android(ANDROID_LOG_INFO, "JNI load GetEnv failed");
}

// JNI ServiceSinkhole

JNIEXPORT void JNICALL
Java_com_nltv_chafenqi_updater_ChafenqiProxy_jni_1init(JNIEnv *env, jobject instance) {
    loglevel = ANDROID_LOG_WARN;

    struct arguments args;
    memset(&args, 0, sizeof(args));
    args.env = env;
    args.instance = instance;
    init(&args);

    if (!lock_initialized) {
        if (pthread_mutex_init(&lock, NULL) == 0)
            lock_initialized = 1;
        else
            log_android(ANDROID_LOG_ERROR, "pthread_mutex_init lock failed");
    }

    if (!thread_lock_initialized) {
        if (pthread_mutex_init(&thread_lock, NULL) == 0)
            thread_lock_initialized = 1;
        else
            log_android(ANDROID_LOG_ERROR, "pthread_mutex_init thread_lock failed");
    }

    // Create signal pipe
    close_pipes();
    if (pipe(pipefds)) {
        log_android(ANDROID_LOG_ERROR, "Create pipe error %d: %s", errno, strerror(errno));
        pipefds[0] = -1;
        pipefds[1] = -1;
    } else {
        for (int i = 0; i < 2; i++) {
            int flags = fcntl(pipefds[i], F_GETFL, 0);
            if (flags < 0 || fcntl(pipefds[i], F_SETFL, flags | O_NONBLOCK) < 0) {
                log_android(ANDROID_LOG_ERROR, "fcntl pipefds[%d] O_NONBLOCK error %d: %s",
                            i, errno, strerror(errno));
                close_pipes();
                break;
            }
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_com_nltv_chafenqi_updater_ChafenqiProxy_jni_1start(
        JNIEnv *env, jobject instance, jint tun, jboolean fwd53, jint rcode, jstring proxyIp,
        jint proxyPort) {
    if (!lock_initialized || !thread_lock_initialized) {
        log_android(ANDROID_LOG_ERROR, "jni_start called before jni_init");
        return JNI_FALSE;
    }

    if (proxyIp == NULL) {
        log_android(ANDROID_LOG_ERROR, "jni_start proxyIp is NULL");
        return JNI_FALSE;
    }

    if (tun < 0) {
        log_android(ANDROID_LOG_ERROR, "jni_start invalid tun fd %d", tun);
        return JNI_FALSE;
    }

    const char *proxy_ip = (*env)->GetStringUTFChars(env, proxyIp, NULL);
    if (proxy_ip == NULL) {
        log_android(ANDROID_LOG_ERROR, "GetStringUTFChars failed");
        return JNI_FALSE;
    }

    if (pthread_mutex_lock(&thread_lock)) {
        log_android(ANDROID_LOG_ERROR, "pthread_mutex_lock thread_lock failed");
        (*env)->ReleaseStringUTFChars(env, proxyIp, proxy_ip);
        return JNI_FALSE;
    }

    jboolean started = JNI_FALSE;
    struct arguments *args = NULL;

    if (has_thread) {
        log_android(ANDROID_LOG_ERROR, "Already running thread %lx", (unsigned long) thread_id);
        goto cleanup;
    }

    if (pipefds[0] < 0 || pipefds[1] < 0) {
        log_android(ANDROID_LOG_ERROR, "Invalid signal pipe %d/%d", pipefds[0], pipefds[1]);
        goto cleanup;
    }

    jint rs = (*env)->GetJavaVM(env, &jvm);
    if (rs != JNI_OK || jvm == NULL) {
        log_android(ANDROID_LOG_ERROR, "GetJavaVM failed");
        goto cleanup;
    }

    // Set non-blocking so TUN reads/writes cannot stall shutdown under backpressure
    int flags = fcntl(tun, F_GETFL, 0);
    if (flags < 0 || fcntl(tun, F_SETFL, flags | O_NONBLOCK) < 0)
        log_android(ANDROID_LOG_ERROR, "fcntl tun O_NONBLOCK error %d: %s",
                    errno, strerror(errno));

    // Get arguments
    args = malloc(sizeof(struct arguments));
    if (args == NULL) {
        log_android(ANDROID_LOG_ERROR, "malloc arguments failed");
        goto cleanup;
    }
    memset(args, 0, sizeof(struct arguments));

    args->instance = (*env)->NewGlobalRef(env, instance);
    if (args->instance == NULL) {
        log_android(ANDROID_LOG_ERROR, "NewGlobalRef failed");
        goto cleanup;
    }

    args->tun = tun;
    args->fwd53 = fwd53;
    args->rcode = rcode;
    snprintf(args->proxyIp, sizeof(args->proxyIp), "%s", proxy_ip);
    args->proxyPort = proxyPort;

    (*env)->ReleaseStringUTFChars(env, proxyIp, proxy_ip);
    proxy_ip = NULL;

    drain_stop_pipe();
    max_tun_msg = 0;
    stop_requested = 0;

    // Start native thread
    pthread_t new_thread = 0;
    int err = pthread_create(&new_thread, NULL, handle_events, (void *) args);
    if (err == 0) {
        thread_id = new_thread;
        has_thread = 1;
        started = JNI_TRUE;
        args = NULL;
        log_android(ANDROID_LOG_WARN, "Started thread %lx", (unsigned long) thread_id);
    } else {
        log_android(ANDROID_LOG_ERROR, "pthread_create error %d: %s", err, strerror(err));
    }

cleanup:
    if (proxy_ip != NULL)
        (*env)->ReleaseStringUTFChars(env, proxyIp, proxy_ip);
    if (args != NULL) {
        if (args->instance != NULL)
            (*env)->DeleteGlobalRef(env, args->instance);
        free(args);
    }
    pthread_mutex_unlock(&thread_lock);
    return started;
}

JNIEXPORT void JNICALL
Java_com_nltv_chafenqi_updater_ChafenqiProxy_jni_1stop(
        JNIEnv *env, jobject instance, jint tun) {
    if (!thread_lock_initialized) {
        log_android(ANDROID_LOG_WARN, "jni_stop called without initialized thread_lock");
        return;
    }

    if (pthread_mutex_lock(&thread_lock)) {
        log_android(ANDROID_LOG_ERROR, "pthread_mutex_lock thread_lock failed");
        return;
    }

    log_android(ANDROID_LOG_WARN, "Stop tun %d has_thread %d thread %lx",
                tun, has_thread, (unsigned long) thread_id);
    if (has_thread) {
        stop_native_locked();
    } else {
        log_android(ANDROID_LOG_WARN, "Not running thread");
    }

    pthread_mutex_unlock(&thread_lock);
}

JNIEXPORT jint JNICALL
Java_com_nltv_chafenqi_updater_ChafenqiProxy_jni_1get_1mtu(JNIEnv *env, jobject instance) {
    return get_mtu();
}


JNIEXPORT void JNICALL
Java_com_nltv_chafenqi_updater_ChafenqiProxy_jni_1done(JNIEnv *env, jobject instance) {
    log_android(ANDROID_LOG_INFO, "Done");

    if (thread_lock_initialized) {
        if (pthread_mutex_lock(&thread_lock) == 0) {
            stop_native_locked();
            pthread_mutex_unlock(&thread_lock);
        } else {
            stop_native_locked();
        }
        if (pthread_mutex_destroy(&thread_lock))
            log_android(ANDROID_LOG_ERROR, "pthread_mutex_destroy thread_lock failed");
        thread_lock_initialized = 0;
    } else {
        stop_native_locked();
    }

    if (lock_initialized) {
        if (pthread_mutex_destroy(&lock))
            log_android(ANDROID_LOG_ERROR, "pthread_mutex_destroy lock failed");
        lock_initialized = 0;
    }

    close_pipes();
}

// JNI Util

JNIEXPORT jstring JNICALL
Java_com_nltv_chafenqi_updater_Util_jni_1getprop(JNIEnv *env, jclass type, jstring name_) {
    const char *name = (*env)->GetStringUTFChars(env, name_, 0);

    char value[PROP_VALUE_MAX + 1] = "";
    __system_property_get(name, value);

    (*env)->ReleaseStringUTFChars(env, name_, name);

    return (*env)->NewStringUTF(env, value);
}

static jmethodID midProtect = NULL;


int protect_socket(const struct arguments *args, int socket) {
    jclass cls = (*args->env)->GetObjectClass(args->env, args->instance);
    if (midProtect == NULL)
        midProtect = jniGetMethodID(args->env, cls, "protect", "(I)Z");

    jboolean isProtected = (*args->env)->CallBooleanMethod(
            args->env, args->instance, midProtect, socket);
    jniCheckException(args->env);

    if (!isProtected) {
        log_android(ANDROID_LOG_ERROR, "protect socket failed");
        return -1;
    }

    (*args->env)->DeleteLocalRef(args->env, cls);

    return 0;
}


jobject jniGlobalRef(JNIEnv *env, jobject cls) {
    jobject gcls = (*env)->NewGlobalRef(env, cls);
    if (gcls == NULL)
        log_android(ANDROID_LOG_ERROR, "Global ref failed (out of memory?)");
    return gcls;
}

jclass jniFindClass(JNIEnv *env, const char *name) {
    jclass cls = (*env)->FindClass(env, name);
    if (cls == NULL)
        log_android(ANDROID_LOG_ERROR, "Class %s not found", name);
    else
        jniCheckException(env);
    return cls;
}

jmethodID jniGetMethodID(JNIEnv *env, jclass cls, const char *name, const char *signature) {
    jmethodID method = (*env)->GetMethodID(env, cls, name, signature);
    if (method == NULL) {
        log_android(ANDROID_LOG_ERROR, "Method %s %s not found", name, signature);
        jniCheckException(env);
    }
    return method;
}

int jniCheckException(JNIEnv *env) {
    jthrowable ex = (*env)->ExceptionOccurred(env);
    if (ex) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
        (*env)->DeleteLocalRef(env, ex);
        return 1;
    }
    return 0;
}