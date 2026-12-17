#include <jni.h>
#include <pthread.h>
#include <android/log.h>
#include <stdlib.h>
#include <stdio.h>
#include "raop.h"
#include <string.h>
#include "logger.h"

// All operations on a receiver handle run on one lifecycle executor. UxPlay
// joins its RTP threads before we drop the last reference to the Kotlin sink.
typedef struct {
    JavaVM *vm;
    jobject sink;
    jmethodID receive;
    dnssd_t *dns;
    raop_t *server;
    int hevc;
} Receiver;

// Native RTP threads deliver many packets. Attach once, then detach at thread
// exit, independent of the receiver lifetime. Java-owned threads stay untouched.
static pthread_once_t init_key = PTHREAD_ONCE_INIT;
static pthread_key_t attached_vm;
static int key_ready;
static void detach(void *value) {
    JavaVM *vm = value;
    (*vm)->DetachCurrentThread(vm);
}
static void create_key(void) {
    key_ready = pthread_key_create(&attached_vm, detach) == 0;
}

static void deliver(Receiver *r, int type, const unsigned char *bytes, int len, int64_t pts) {
    if (len < 0 || len > (type == 10 ? 8388608 : 4194304)) {
        if (type != 1 && type != 10) return;
        len = 0; // signal a discontinuity instead of silently losing a reference
    }
    JNIEnv *env = NULL;
    JavaVM *vm = r->vm;
    int detached = (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_EDETACHED;
    if (detached && (*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return;
    if (!env) return;
    if (detached) {
        pthread_once(&init_key, create_key);
        if (key_ready && !pthread_setspecific(attached_vm, vm)) detached = 0;
    }
    jbyteArray data = NULL;
    if (len) {
        data = (*env)->NewByteArray(env, len);
        if (data) (*env)->SetByteArrayRegion(env, data, 0, len, (const jbyte *)bytes);
    }
    if (!(*env)->ExceptionCheck(env))
        (*env)->CallVoidMethod(env, r->sink, r->receive, (jint)type, data, (jlong)pts);
    if (data) (*env)->DeleteLocalRef(env, data);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
    if (detached) (*vm)->DetachCurrentThread(vm);
}

static void video(void *ctx, raop_ntp_t *ntp, video_decode_struct *frame) {
    deliver(ctx, frame->is_h265 ? 10 : 1, frame->data, frame->data_len, frame->ntp_time_remote / 1000);
}
static void audio(void *ctx, raop_ntp_t *ntp, audio_decode_struct *frame) {
    if (frame->ct == 8 || frame->ct == 4)
        deliver(ctx, frame->ct, frame->data, frame->data_len, frame->ntp_time_remote / 1000);
}
static int format(void *ctx, video_codec_t codec, unsigned short sw, unsigned short sh,
                  unsigned short x, unsigned short y, unsigned short w, unsigned short h) {
    if (codec != VIDEO_CODEC_H264 && !(codec == VIDEO_CODEC_H265 && ((Receiver *)ctx)->hevc)) return -1;
    deliver(ctx, 2, NULL, 0, ((int64_t)w << 16) | h);
    return 0;
}
static void contact(void *ctx, int stage) { deliver(ctx, 9, NULL, 0, stage); }
static void connected(void *ctx) { contact(ctx, 1); }
static void negotiating(void *ctx) { deliver(ctx, 6, NULL, 0, 0); }
static void requested(void *ctx, char *id, char *model, char *name, bool *admit) {
    // Send only the phase to the UI, never the device name or ID.
    if (*admit) deliver(ctx, 5, NULL, 0, 0);
}
static void running(void *ctx, bool active) {
    deliver(ctx, active ? 3 : 0, NULL, 0, 0);
}
static void reset(void *ctx, reset_type_t type) { running(ctx, false); }
static void disconnect(void *ctx, int reason) { running(ctx, false); }
static void noop(void *ctx) {}
static double volume(void *ctx) { return 0; }
static void log_line(void *ctx, int level, const char *msg) {
    __android_log_write(ANDROID_LOG_WARN, "BondCast.Native", msg);
}

static raop_callbacks_t callbacks(Receiver *r) {
    raop_callbacks_t cb = {
        .cls = r, .conn_init = connected, .mirror_contact = contact,
        .mirror_negotiating = negotiating, .report_client_request = requested, .video_process = video, .audio_process = audio,
        .video_set_codec_and_size = format, .video_pause = noop, .video_resume = noop,
        .video_reset = reset, .conn_feedback = noop, .conn_reset = disconnect,
        .audio_set_client_volume = volume, .mirror_video_running = running
    };
    return cb;
}

JNIEXPORT void JNICALL Java_home_bondcast_Mirror_stop(JNIEnv *env, jobject self, jlong handle) {
    Receiver *r = (Receiver *)(intptr_t)handle;
    if (!r) return;
    dnssd_unregister(r->dns);
    raop_destroy(r->server);
    dnssd_destroy(r->dns);
    (*env)->DeleteGlobalRef(env, r->sink);
    free(r);
}

JNIEXPORT jlong JNICALL Java_home_bondcast_Mirror_start(JNIEnv *env, jobject self, jbyteArray id, jboolean alternate, jint height, jint fps) {
    if (height != 720 && height != 1080 && height != 1440 && height != 2160) return 0;
    if (fps != 30 && fps != 60 && fps != 120) return 0;
    Receiver *r = calloc(1, sizeof(*r));
    if (!r) return 0;
    (*env)->GetJavaVM(env, &r->vm);
    r->sink = (*env)->NewGlobalRef(env, self);
    r->receive = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, self), "packet", "(I[BJ)V");
    unsigned char mac[6];
    (*env)->GetByteArrayRegion(env, id, 0, 6, (jbyte *)mac);
    char address[18];
    snprintf(address, sizeof(address), "%02X:%02X:%02X:%02X:%02X:%02X",
             mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
    ntp_global_init();
    int err = 0;
    const char *name = alternate ? "BondCast TV" : "BondCast";
    r->dns = dnssd_init(name, strlen(name), (char *)mac, 6, 0, &err);
    if (!r->dns) goto fail;
    r->dns->ipv4_discovery_only = alternate;
    // Match UxPlay's default for a single sender without a pairing PIN.
    dnssd_set_airplay_features(r->dns, 27, 0);
    // Screen mirroring only. We do not implement standalone photo/slideshow routes.
    dnssd_set_airplay_features(r->dns, 1, 0);
    dnssd_set_airplay_features(r->dns, 5, 0);
    // ScreenRotate asks the receiver to orient the pixels. Our SurfaceView
    // only scales decoded frames, so leave rotation to the sender. This bit
    // drives both DNS-SD records and /info displays[0].rotation.
    dnssd_set_airplay_features(r->dns, 8, 0);
    // Announce ScreenMultiCodec for 1440p and 4K, keeping 1080p as the AVC fallback.
    r->hevc = height > 1080;
    dnssd_set_airplay_features(r->dns, 42, r->hevc);
    raop_callbacks_t cb = callbacks(r);
    r->server = raop_init(&cb);
    if (!r->server) goto fail;
    raop_set_plist(r->server, "width", height * 16 / 9);
    raop_set_plist(r->server, "height", height);
    raop_set_plist(r->server, "maxFPS", fps);
    // /info describes the virtual display. Preserve the 60 Hz timing for 30/60 fps.
    raop_set_plist(r->server, "refreshRate", fps == 120 ? 120 : 60);
    raop_set_log_callback(r->server, log_line, NULL);
    raop_set_log_level(r->server, LOGGER_WARNING);
    if (raop_init2(r->server, 0, address, "")) {
        free(r->server);
        r->server = NULL;
        goto fail;
    }
    raop_set_dnssd(r->server, r->dns);
    // Keep cached SRV records usable across refreshes. A TV may already
    // have a service on this port, so retain the ephemeral port fallback.
    unsigned short port = alternate ? 17101 : 17100;
    if (raop_start_httpd(r->server, &port) <= 0) {
        port = 0;
        if (raop_start_httpd(r->server, &port) <= 0) goto fail;
    }
    raop_set_port(r->server, port);
    if (dnssd_register_raop(r->dns, port) || dnssd_register_airplay(r->dns, port)) goto fail;
    __android_log_print(ANDROID_LOG_INFO, "BondCast.Native", "Mirror listening on %u", port);
    return (jlong)(intptr_t)r;
fail:
    Java_home_bondcast_Mirror_stop(env, self, (jlong)(intptr_t)r);
    return 0;
}

#ifdef BONDCAST_PROBE
#include "../../debug/cpp/probe.inc"
#endif
