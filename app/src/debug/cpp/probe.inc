// Synthetic media fixture only. No production receiver, DNS advertisement or pairing.
#include "raop_rtp_mirror.h"

typedef struct {
    Receiver sink;
    raop_ntp_t *clock;
    raop_rtp_mirror_t *stream;
    logger_t *logger;
} Probe;

JNIEXPORT jlong JNICALL Java_home_bondcast_test_DecoderProbe_openStream(
        JNIEnv *env, jobject self, jobject target, jintArray portOut) {
    Probe *p = calloc(1, sizeof(*p));
    Receiver *r = &p->sink;
    r->hevc = 1; // Permit synthetic hvc1 configuration records on the loopback probe.
    (*env)->GetJavaVM(env, &r->vm);
    r->sink = (*env)->NewGlobalRef(env, target);
    r->receive = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, target), "packet", "(I[BJ)V");
    raop_callbacks_t cb = callbacks(r);
    p->logger = logger_init();
    logger_set_callback(p->logger, log_line, NULL);
    timing_protocol_t timing = TP_NONE;
    p->clock = raop_ntp_init(p->logger, &cb, "127.0.0.1", 4, 0, &timing);
    unsigned char key[16] = {0};
    uint64_t id = 42;
    p->stream = raop_rtp_mirror_init(p->logger, &cb, p->clock, "127.0.0.1", 4, key);
    unsigned short port = 0;
    raop_rtp_mirror_init_aes(p->stream, &id);
    raop_rtp_mirror_start(p->stream, &port, 0);
    jint result = port;
    (*env)->SetIntArrayRegion(env, portOut, 0, 1, &result);
    return (jlong)(intptr_t)p;
}
JNIEXPORT void JNICALL Java_home_bondcast_test_DecoderProbe_closeStream(
        JNIEnv *env, jobject self, jlong handle) {
    Probe *p = (Probe *)(intptr_t)handle;
    raop_rtp_mirror_destroy(p->stream);
    raop_ntp_destroy(p->clock);
    logger_destroy(p->logger);
    (*env)->DeleteGlobalRef(env,p->sink.sink);
    free(p);
}
