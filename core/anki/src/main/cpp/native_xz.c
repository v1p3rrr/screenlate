#include <jni.h>
#include <lzma.h>
#include <stdint.h>
#include <stdlib.h>

#define NATIVE_XZ_BUF_SIZE (256u * 1024u)

typedef struct {
    lzma_stream strm;
    uint8_t *in_buf;
    size_t in_cap;
    uint8_t *out_buf;
    size_t out_cap;
} NativeXzDecoder;

static void throw_io_exception(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass cls = (*env)->FindClass(env, "java/io/IOException");
    if (cls != NULL) {
        (*env)->ThrowNew(env, cls, message);
    }
}

JNIEXPORT jlong JNICALL
Java_com_vpr_screenlate_core_anki_audio_NativeXzInputStream_nativeCreate(
    JNIEnv *env,
    jclass clazz,
    jint threads,
    jlong memlimit_threading,
    jlong memlimit_stop
) {
    (void)clazz;
    if (threads < 1 || threads > 8 || memlimit_threading <= 0 || memlimit_stop < memlimit_threading) {
        throw_io_exception(env, "Invalid native XZ decoder parameters");
        return 0;
    }

    NativeXzDecoder *ctx = (NativeXzDecoder *)calloc(1, sizeof(NativeXzDecoder));
    if (ctx == NULL) {
        throw_io_exception(env, "Out of memory allocating XZ decoder");
        return 0;
    }
    ctx->in_cap = NATIVE_XZ_BUF_SIZE;
    ctx->out_cap = NATIVE_XZ_BUF_SIZE;
    ctx->in_buf = (uint8_t *)malloc(ctx->in_cap);
    ctx->out_buf = (uint8_t *)malloc(ctx->out_cap);
    if (ctx->in_buf == NULL || ctx->out_buf == NULL) {
        free(ctx->in_buf);
        free(ctx->out_buf);
        free(ctx);
        throw_io_exception(env, "Out of memory allocating XZ buffers");
        return 0;
    }

    ctx->strm = (lzma_stream)LZMA_STREAM_INIT;
    lzma_mt mt = {
        .flags = LZMA_CONCATENATED | LZMA_FAIL_FAST,
        .threads = (uint32_t)threads,
        .timeout = 0,
        .memlimit_threading = (uint64_t)memlimit_threading,
        .memlimit_stop = (uint64_t)memlimit_stop,
    };

    lzma_ret ret = lzma_stream_decoder_mt(&ctx->strm, &mt);
    if (ret != LZMA_OK) {
        lzma_end(&ctx->strm);
        free(ctx->in_buf);
        free(ctx->out_buf);
        free(ctx);
        throw_io_exception(env, "Failed to initialize native XZ decoder");
        return 0;
    }

    return (jlong)(uintptr_t)ctx;
}

JNIEXPORT jint JNICALL
Java_com_vpr_screenlate_core_anki_audio_NativeXzInputStream_nativeDecode(
    JNIEnv *env,
    jclass clazz,
    jlong handle,
    jbyteArray in_bytes,
    jint in_off,
    jint in_len,
    jbyteArray out_bytes,
    jint out_off,
    jint out_len,
    jboolean finish,
    jintArray counts
) {
    (void)clazz;
    if (handle == 0 || out_bytes == NULL || counts == NULL) {
        throw_io_exception(env, "Invalid native XZ decoder state");
        return (jint)LZMA_PROG_ERROR;
    }
    if (in_off < 0 || in_len < 0 || out_off < 0 || out_len <= 0) {
        throw_io_exception(env, "Invalid native XZ buffer range");
        return (jint)LZMA_PROG_ERROR;
    }

    jsize out_array_len = (*env)->GetArrayLength(env, out_bytes);
    jsize counts_len = (*env)->GetArrayLength(env, counts);
    if (counts_len < 2 || out_off > out_array_len || out_len > out_array_len - out_off) {
        throw_io_exception(env, "Output buffer out of bounds");
        return (jint)LZMA_PROG_ERROR;
    }

    NativeXzDecoder *ctx = (NativeXzDecoder *)(uintptr_t)handle;
    size_t chunk_in = 0;
    if (in_len > 0) {
        if (in_bytes == NULL) {
            throw_io_exception(env, "Missing input buffer");
            return (jint)LZMA_PROG_ERROR;
        }
        jsize in_array_len = (*env)->GetArrayLength(env, in_bytes);
        if (in_off > in_array_len || in_len > in_array_len - in_off) {
            throw_io_exception(env, "Input buffer out of bounds");
            return (jint)LZMA_PROG_ERROR;
        }
        chunk_in = (size_t)in_len < ctx->in_cap ? (size_t)in_len : ctx->in_cap;
        (*env)->GetByteArrayRegion(env, in_bytes, in_off, (jsize)chunk_in, (jbyte *)ctx->in_buf);
        if ((*env)->ExceptionCheck(env)) return (jint)LZMA_PROG_ERROR;
    }

    size_t chunk_out = (size_t)out_len < ctx->out_cap ? (size_t)out_len : ctx->out_cap;
    ctx->strm.next_in = ctx->in_buf;
    ctx->strm.avail_in = chunk_in;
    ctx->strm.next_out = ctx->out_buf;
    ctx->strm.avail_out = chunk_out;

    // Only signal LZMA_FINISH when all remaining buffered input bytes are presented in this call.
    lzma_action action = (finish != JNI_FALSE && chunk_in == (size_t)in_len) ? LZMA_FINISH : LZMA_RUN;
    lzma_ret ret = lzma_code(&ctx->strm, action);

    jint consumed = (jint)(chunk_in - ctx->strm.avail_in);
    jint produced = (jint)(chunk_out - ctx->strm.avail_out);
    if (produced > 0) {
        (*env)->SetByteArrayRegion(env, out_bytes, out_off, produced, (jbyte *)ctx->out_buf);
        if ((*env)->ExceptionCheck(env)) return (jint)LZMA_PROG_ERROR;
    }

    jint pair[2] = { consumed, produced };
    (*env)->SetIntArrayRegion(env, counts, 0, 2, pair);
    return (jint)ret;
}

JNIEXPORT void JNICALL
Java_com_vpr_screenlate_core_anki_audio_NativeXzInputStream_nativeClose(
    JNIEnv *env,
    jclass clazz,
    jlong handle
) {
    (void)env;
    (void)clazz;
    if (handle == 0) return;
    NativeXzDecoder *ctx = (NativeXzDecoder *)(uintptr_t)handle;
    lzma_end(&ctx->strm);
    free(ctx->in_buf);
    free(ctx->out_buf);
    free(ctx);
}
