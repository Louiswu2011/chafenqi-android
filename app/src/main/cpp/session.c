//
// Created by Louis Wu on 2023/10/28.
//
#include "tun2http.h"

struct ng_session *ng_session = NULL;

static void notify_native_started(JNIEnv *env, jobject instance) {
    if (env == NULL || instance == NULL)
        return;

    jclass cls = (*env)->GetObjectClass(env, instance);
    if (cls == NULL) {
        jniCheckException(env);
        return;
    }

    jmethodID mid = jniGetMethodID(env, cls, "nativeStarted", "()V");
    if (mid != NULL) {
        (*env)->CallVoidMethod(env, instance, mid);
        jniCheckException(env);
    }

    (*env)->DeleteLocalRef(env, cls);
}

static void report_native_exit(JNIEnv *env, jobject instance, const char *reason) {
    if (env == NULL || instance == NULL)
        return;

    jclass cls = (*env)->GetObjectClass(env, instance);
    if (cls == NULL) {
        jniCheckException(env);
        return;
    }

    jmethodID mid = jniGetMethodID(env, cls, "nativeExit", "(Ljava/lang/String;)V");
    if (mid != NULL) {
        jstring jreason = (*env)->NewStringUTF(env, reason != NULL ? reason : "native event loop exited");
        if (jreason != NULL) {
            (*env)->CallVoidMethod(env, instance, mid, jreason);
            jniCheckException(env);
            (*env)->DeleteLocalRef(env, jreason);
        } else {
            jniCheckException(env);
        }
    }

    (*env)->DeleteLocalRef(env, cls);
}

void init(const struct arguments *args) {
    ng_session = NULL;
}

void clear() {
    struct ng_session *s = ng_session;
    while (s != NULL) {
        if (s->socket >= 0 && close(s->socket))
            log_android(ANDROID_LOG_ERROR, "close %d error %d: %s",
                        s->socket, errno, strerror(errno));
        if (s->protocol == IPPROTO_TCP)
            clear_tcp_data(&s->tcp);
        struct ng_session *p = s;
        s = s->next;
        free(p);
    }
    ng_session = NULL;
}

void *handle_events(void *a) {
    struct arguments *args = (struct arguments *) a;
    const int tun = args->tun;
    const pthread_t self = pthread_self();
    log_android(ANDROID_LOG_WARN, "Start events tun=%d thread %lx", tun, (unsigned long) self);

    JNIEnv *env = NULL;
    int attached = 0;
    int epoll_fd = -1;
    int stopping = 0;
    const char *exit_reason = NULL;

    // Attach to Java
    jint rs = (*jvm)->AttachCurrentThread(jvm, &env, NULL);
    if (rs != JNI_OK || env == NULL) {
        log_android(ANDROID_LOG_ERROR, "AttachCurrentThread failed");
        exit_reason = "AttachCurrentThread failed";
        goto cleanup;
    }
    attached = 1;
    args->env = env;

    // Get max sessions
    int maxsessions = 1024;
    struct rlimit rlim;
    if (getrlimit(RLIMIT_NOFILE, &rlim))
        log_android(ANDROID_LOG_WARN, "getrlimit error %d: %s", errno, strerror(errno));
    else
        log_android(ANDROID_LOG_WARN, "getrlimit soft %d hard %d max sessions %d",
                    rlim.rlim_cur, rlim.rlim_max, maxsessions);
    maxsessions = (int) (rlim.rlim_cur * SESSION_LIMIT / 100);
    if (maxsessions > 1000)
        maxsessions = 1000;

    // Terminate existing sessions not allowed anymore
    check_allowed(args);

    // Open epoll file
    epoll_fd = epoll_create(1);
    if (epoll_fd < 0) {
        log_android(ANDROID_LOG_ERROR, "epoll create error %d: %s", errno, strerror(errno));
        exit_reason = "epoll_create failed";
        goto cleanup;
    }

    // Monitor stop events
    struct epoll_event ev_pipe;
    memset(&ev_pipe, 0, sizeof(struct epoll_event));
    ev_pipe.events = EPOLLIN | EPOLLERR;
    ev_pipe.data.ptr = &ev_pipe;
    if (epoll_ctl(epoll_fd, EPOLL_CTL_ADD, pipefds[0], &ev_pipe)) {
        log_android(ANDROID_LOG_ERROR, "epoll add pipe error %d: %s", errno, strerror(errno));
        exit_reason = "epoll_ctl pipe failed";
        goto cleanup;
    }

    // Monitor tun events
    struct epoll_event ev_tun;
    memset(&ev_tun, 0, sizeof(struct epoll_event));
    ev_tun.events = EPOLLIN | EPOLLERR;
    ev_tun.data.ptr = NULL;
    if (epoll_ctl(epoll_fd, EPOLL_CTL_ADD, tun, &ev_tun)) {
        log_android(ANDROID_LOG_ERROR, "epoll add tun error %d: %s", errno, strerror(errno));
        exit_reason = "epoll_ctl tun failed";
        goto cleanup;
    }

    if (!stop_requested) {
        notify_native_started(env, args->instance);
    }

    // Loop
    long long last_check = 0;
    while (!stopping && !stop_requested) {
        log_android(ANDROID_LOG_DEBUG, "Loop thread %lx", (unsigned long) self);

        int recheck = 0;
        int timeout = EPOLL_TIMEOUT;

        // Count sessions
        int isessions = 0;
        int usessions = 0;
        int tsessions = 0;
        struct ng_session *s = ng_session;
        while (s != NULL) {
            if (s->protocol == IPPROTO_ICMP || s->protocol == IPPROTO_ICMPV6) {
                if (!s->icmp.stop)
                    isessions++;
            } else if (s->protocol == IPPROTO_UDP) {
                if (s->udp.state == UDP_ACTIVE)
                    usessions++;
            } else if (s->protocol == IPPROTO_TCP) {
                if (s->tcp.state != TCP_CLOSING && s->tcp.state != TCP_CLOSE)
                    tsessions++;
                if (s->socket >= 0)
                    recheck = recheck | monitor_tcp_session(args, s, epoll_fd);
            }
            s = s->next;
        }
        int sessions = isessions + usessions + tsessions;

        // Check sessions
        long long ms = get_ms();
        if (ms - last_check > EPOLL_MIN_CHECK) {
            last_check = ms;

            time_t now = time(NULL);
            struct ng_session *sl = NULL;
            s = ng_session;
            while (s != NULL) {
                int del = 0;
                if (s->protocol == IPPROTO_ICMP || s->protocol == IPPROTO_ICMPV6) {
                    del = check_icmp_session(args, s, sessions, maxsessions);
                    if (!s->icmp.stop && !del) {
                        int stimeout = s->icmp.time +
                                       get_icmp_timeout(&s->icmp, sessions, maxsessions) - now + 1;
                        if (stimeout > 0 && stimeout < timeout)
                            timeout = stimeout;
                    }
                } else if (s->protocol == IPPROTO_UDP) {
                    del = check_udp_session(args, s, sessions, maxsessions);
                    if (s->udp.state == UDP_ACTIVE && !del) {
                        int stimeout = s->udp.time +
                                       get_udp_timeout(&s->udp, sessions, maxsessions) - now + 1;
                        if (stimeout > 0 && stimeout < timeout)
                            timeout = stimeout;
                    }
                } else if (s->protocol == IPPROTO_TCP) {
                    del = check_tcp_session(args, s, sessions, maxsessions);
                    if (s->tcp.state != TCP_CLOSING && s->tcp.state != TCP_CLOSE && !del) {
                        int stimeout = s->tcp.time +
                                       get_tcp_timeout(&s->tcp, sessions, maxsessions) - now + 1;
                        if (stimeout > 0 && stimeout < timeout)
                            timeout = stimeout;
                    }
                }

                if (del) {
                    if (sl == NULL)
                        ng_session = s->next;
                    else
                        sl->next = s->next;

                    struct ng_session *c = s;
                    s = s->next;
                    if (c->protocol == IPPROTO_TCP)
                        clear_tcp_data(&c->tcp);
                    free(c);
                } else {
                    sl = s;
                    s = s->next;
                }
            }
        } else {
            recheck = 1;
            log_android(ANDROID_LOG_DEBUG, "Skipped session checks");
        }

        log_android(ANDROID_LOG_DEBUG,
                    "sessions ICMP %d UDP %d TCP %d max %d/%d timeout %d recheck %d",
                    isessions, usessions, tsessions, sessions, maxsessions, timeout, recheck);

        // Poll
        struct epoll_event ev[EPOLL_EVENTS];
        int ready = epoll_wait(epoll_fd, ev, EPOLL_EVENTS,
                               recheck ? EPOLL_MIN_CHECK : timeout * 1000);

        if (ready < 0) {
            if (errno == EINTR) {
                log_android(ANDROID_LOG_DEBUG,
                            "epoll interrupted tun %d thread %lx", tun, (unsigned long) self);
                continue;
            } else {
                log_android(ANDROID_LOG_ERROR,
                            "epoll tun %d thread %lx error %d: %s",
                            tun, (unsigned long) self, errno, strerror(errno));
                exit_reason = "epoll_wait error";
                break;
            }
        }

        if (ready == 0)
            log_android(ANDROID_LOG_DEBUG, "epoll timeout");
        else {

            if (pthread_mutex_lock(&lock))
                log_android(ANDROID_LOG_ERROR, "pthread_mutex_lock failed");

            int error = 0;

            for (int i = 0; i < ready && !stopping && !stop_requested; i++) {
                if (ev[i].data.ptr == &ev_pipe) {
                    // Check pipe
                    stopping = 1;
                    uint8_t buffer[16];
                    ssize_t read_bytes;
                    do {
                        read_bytes = read(pipefds[0], buffer, sizeof(buffer));
                    } while (read_bytes > 0 || (read_bytes < 0 && errno == EINTR));
                    if (read_bytes < 0 && errno != EAGAIN && errno != EWOULDBLOCK) {
                        log_android(ANDROID_LOG_WARN, "Read pipe error %d: %s",
                                    errno, strerror(errno));
                        if (!stop_requested && exit_reason == NULL)
                            exit_reason = "stop pipe read error";
                    } else {
                        log_android(ANDROID_LOG_WARN, "Read pipe");
                        if (!stop_requested && exit_reason == NULL)
                            exit_reason = "stop pipe closed";
                    }
                    break;

                } else if (ev[i].data.ptr == NULL) {
                    // Check upstream
                    log_android(ANDROID_LOG_DEBUG, "epoll ready %d/%d in %d out %d err %d hup %d",
                                i, ready,
                                (ev[i].events & EPOLLIN) != 0,
                                (ev[i].events & EPOLLOUT) != 0,
                                (ev[i].events & EPOLLERR) != 0,
                                (ev[i].events & EPOLLHUP) != 0);

                    if (ev[i].events & (EPOLLERR | EPOLLHUP)) {
                        error = 1;
                        exit_reason = (ev[i].events & EPOLLERR) ? "tun epoll error" : "tun hangup";
                    } else {
                        int batch = 0;
                        while (!error && !stop_requested && batch < MAX_READ_BATCH && is_readable(tun)) {
                            if (check_tun(args, &ev[i], epoll_fd, sessions, maxsessions) < 0) {
                                error = 1;
                                exit_reason = "tun read error";
                            }
                            batch++;
                        }
                    }

                } else {
                    // Check downstream
                    struct ng_session *session = (struct ng_session *) ev[i].data.ptr;
                    log_android(ANDROID_LOG_DEBUG,
                                "epoll ready %d/%d in %d out %d err %d hup %d prot %d sock %d",
                                i, ready,
                                (ev[i].events & EPOLLIN) != 0,
                                (ev[i].events & EPOLLOUT) != 0,
                                (ev[i].events & EPOLLERR) != 0,
                                (ev[i].events & EPOLLHUP) != 0,
                                session->protocol,
                                session->socket);

                    if (session->protocol == IPPROTO_ICMP ||
                        session->protocol == IPPROTO_ICMPV6)
                        check_icmp_socket(args, &ev[i]);
                    else if (session->protocol == IPPROTO_UDP) {
                        if (ev[i].events & EPOLLERR) {
                            check_udp_socket(args, &ev[i]);
                        } else {
                            int batch = 0;
                            while (!(ev[i].events & EPOLLERR) && (ev[i].events & EPOLLIN) &&
                                   !stop_requested && batch < MAX_READ_BATCH &&
                                   session->udp.state == UDP_ACTIVE &&
                                   session->socket >= 0 &&
                                   is_readable(session->socket)) {
                                check_udp_socket(args, &ev[i]);
                                batch++;
                            }
                        }
                    } else if (session->protocol == IPPROTO_TCP)
                        check_tcp_socket(args, &ev[i], epoll_fd);
                }

                if (error)
                    break;
            }

            if (pthread_mutex_unlock(&lock))
                log_android(ANDROID_LOG_ERROR, "pthread_mutex_unlock failed");

            if (error)
                break;
        }
    }

cleanup:
    // Close epoll file
    if (epoll_fd >= 0 && close(epoll_fd))
        log_android(ANDROID_LOG_ERROR,
                    "epoll close error %d: %s", errno, strerror(errno));

    if (attached && env != NULL) {
        if (!stop_requested) {
            report_native_exit(
                    env,
                    args->instance,
                    exit_reason != NULL ? exit_reason : "native event loop exited");
        }

        if (args->instance != NULL)
            (*env)->DeleteGlobalRef(env, args->instance);

        // Detach from Java
        rs = (*jvm)->DetachCurrentThread(jvm);
        if (rs != JNI_OK)
            log_android(ANDROID_LOG_ERROR, "DetachCurrentThread failed");
    }

    // Cleanup
    free(args);

    log_android(ANDROID_LOG_WARN, "Stopped events tun=%d thread %lx", tun, (unsigned long) self);
    return NULL;
}

void check_allowed(const struct arguments *args) {
    char source[INET6_ADDRSTRLEN + 1];
    char dest[INET6_ADDRSTRLEN + 1];

    struct ng_session *l = NULL;
    struct ng_session *s = ng_session;
    while (s != NULL) {
        if (s->protocol == IPPROTO_ICMP || s->protocol == IPPROTO_ICMPV6) {
            if (!s->icmp.stop) {
                if (s->icmp.version == 4) {
                    inet_ntop(AF_INET, &s->icmp.saddr.ip4, source, sizeof(source));
                    inet_ntop(AF_INET, &s->icmp.daddr.ip4, dest, sizeof(dest));
                } else {
                    inet_ntop(AF_INET6, &s->icmp.saddr.ip6, source, sizeof(source));
                    inet_ntop(AF_INET6, &s->icmp.daddr.ip6, dest, sizeof(dest));
                }


                s->icmp.stop = 1;
                log_android(ANDROID_LOG_WARN, "ICMP terminate %d uid %d",
                            s->socket, s->icmp.uid);
            }

        } else if (s->protocol == IPPROTO_UDP) {
            if (s->udp.state == UDP_ACTIVE) {
                if (s->udp.version == 4) {
                    inet_ntop(AF_INET, &s->udp.saddr.ip4, source, sizeof(source));
                    inet_ntop(AF_INET, &s->udp.daddr.ip4, dest, sizeof(dest));
                } else {
                    inet_ntop(AF_INET6, &s->udp.saddr.ip6, source, sizeof(source));
                    inet_ntop(AF_INET6, &s->udp.daddr.ip6, dest, sizeof(dest));
                }

                s->udp.state = UDP_FINISHING;
                log_android(ANDROID_LOG_WARN, "UDP terminate session socket %d uid %d",
                            s->socket, s->udp.uid);
            } else if (s->udp.state == UDP_BLOCKED) {
                log_android(ANDROID_LOG_WARN, "UDP remove blocked session uid %d", s->udp.uid);

                if (l == NULL)
                    ng_session = s->next;
                else
                    l->next = s->next;

                struct ng_session *c = s;
                s = s->next;
                free(c);
                continue;
            }

        } else if (s->protocol == IPPROTO_TCP) {
            if (s->tcp.state != TCP_CLOSING && s->tcp.state != TCP_CLOSE) {
                if (s->tcp.version == 4) {
                    inet_ntop(AF_INET, &s->tcp.saddr.ip4, source, sizeof(source));
                    inet_ntop(AF_INET, &s->tcp.daddr.ip4, dest, sizeof(dest));
                } else {
                    inet_ntop(AF_INET6, &s->tcp.saddr.ip6, source, sizeof(source));
                    inet_ntop(AF_INET6, &s->tcp.daddr.ip6, dest, sizeof(dest));
                }

                write_rst(args, &s->tcp);
                log_android(ANDROID_LOG_WARN, "TCP terminate socket %d uid %d",
                            s->socket, s->tcp.uid);
            }

        }

        l = s;
        s = s->next;
    }
}