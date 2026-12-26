// Synthetic media fixture only. No production receiver, DNS advertisement or pairing.
#include "raop_rtp_mirror.h"
#include "raop_buffer.h"

// Feed RTP markers through the same reorder buffer as live audio. Start just
// before the 16-bit wrap and withhold sequence 65535 until a simulated resend.
JNIEXPORT jint JNICALL Java_home_bondcast_test_DecoderProbe_audioGap(
        JNIEnv *env, jobject self, jint ct, jint repairAfter) {
    unsigned char zero[16] = {0};
    unsigned char marker[16] = {0x80, 0x60, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x68, 0x34, 0};
    raop_buffer_t *buffer = raop_buffer_init(NULL, zero, zero);
    if (!buffer) return -1;
    int result = -1;
    unsigned short next = 65534;
    for (int after = 0; after <= 256; after++) {
        unsigned short seq = after ? after - 1 : 65534;
        marker[2] = seq >> 8;
        marker[3] = seq;
        raop_buffer_enqueue(buffer, marker, sizeof(marker), 1);
        if (after == repairAfter) {
            marker[2] = marker[3] = 0xff;
            raop_buffer_enqueue(buffer, marker, sizeof(marker), 1);
        }
        unsigned int length;
        uint32_t ts;
        void *packet;
        while ((packet = raop_buffer_dequeue(buffer, &length, &ts, &seq, ct))) {
            free(packet);
            if (seq != next && !(next == 65535 && seq == 0 && repairAfter < 0)) {
                result = -1;
                goto done;
            }
            next = seq + 1;
            if (seq == 0) result = after;
        }
        if (result >= 0) {
            if (next != after) result = -1;
            break;
        }
    }
done:
    raop_buffer_destroy(buffer);
    return result;
}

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
