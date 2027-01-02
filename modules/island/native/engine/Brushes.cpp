// SPDX-License-Identifier: GPL-3.0-only
#include "Skiko.h"
#include <new>

namespace {
void dispose(JNIEnv* env, jclass managed, skiko::Brushes* brushes) {
    using skiko::api;
    if (brushes->solid) api.release(env, managed, api.paintFinalizer, brushes->solid);
    if (brushes->glow) api.release(env, managed, api.paintFinalizer, brushes->glow);
    if (brushes->highlight) api.release(env, managed, api.paintFinalizer, brushes->highlight);
    if (brushes->colors) env->DeleteGlobalRef(brushes->colors);
    delete brushes;
}

void rgba(jint argb, float* out) {
    const auto color = static_cast<unsigned>(argb);
    out[0] = ((color >> 16) & 255) / 255.f;
    out[1] = ((color >> 8) & 255) / 255.f;
    out[2] = (color & 255) / 255.f;
    out[3] = (color >> 24) / 255.f;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_solitaire_spwisland_ui_gpu_NativeDraw_createBrushes(JNIEnv* env, jobject) {
    using namespace skiko;
    const auto paint = skiko::localClass(env, api.paintClass);
    const auto managed = skiko::localClass(env, api.managedClass);
    if (!paint || !managed) return 0;
    const auto colors = env->NewFloatArray(8);
    if (!colors) return 0;
    auto* brushes = new (std::nothrow) Brushes{};
    if (!brushes) return 0;
    brushes->colors = static_cast<jfloatArray>(env->NewGlobalRef(colors));
    env->DeleteLocalRef(colors);
    if (!brushes->colors) { delete brushes; return 0; }
    brushes->solid = api.makePaint(env, paint);
    brushes->glow = api.makePaint(env, paint);
    brushes->highlight = api.makePaint(env, paint);
    if (!brushes->solid || !brushes->glow || !brushes->highlight) {
        dispose(env, managed, brushes);
        return 0;
    }
    api.antiAlias(env, paint, brushes->solid, JNI_TRUE);
    api.antiAlias(env, paint, brushes->glow, JNI_TRUE);
    api.antiAlias(env, paint, brushes->highlight, JNI_TRUE);
    api.mode(env, paint, brushes->glow, 1); // STROKE
    api.cap(env, paint, brushes->glow, 1); // ROUND
    api.join(env, paint, brushes->glow, 1); // ROUND
    return reinterpret_cast<jlong>(brushes);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_solitaire_spwisland_ui_gpu_NativeDraw_destroyBrushes(JNIEnv* env, jobject, jlong handle) {
    if (!handle) return;
    if (auto managed = skiko::localClass(env, skiko::api.managedClass))
        dispose(env, managed, reinterpret_cast<skiko::Brushes*>(handle));
}

jlong skiko::Brushes::gradient(JNIEnv* env, jclass paint, float left, float right,
                               jint first, jint last, float opacity) const {
    // There may be many gradients in a single native draw call.
    if (env->PushLocalFrame(2) < 0) return 0;
    struct Frame {
        JNIEnv* env;
        ~Frame() { env->PopLocalFrame(nullptr); }
    } frame{env};
    const auto type = skiko::localClass(env, api.shaderClass);
    const auto managed = skiko::localClass(env, api.managedClass);
    if (!type || !managed) return 0;
    float values[8];
    rgba(first, values);
    rgba(last, values + 4);
    env->SetFloatArrayRegion(colors, 0, 8, values);
    if (env->ExceptionCheck()) return 0;
    // Two evenly spaced stops. CLAMP, unpremultiplied, destination space, shorter hue.
    const auto shader = api.linear(env, type, left, 0, right, 0, colors, 0, nullptr, 2, 0, 0, 0, 0, nullptr);
    if (!shader || env->ExceptionCheck()) return 0;
    api.shader(env, paint, highlight, shader);
    // Paint retains the shader until the next assignment or scene close.
    api.release(env, managed, api.shaderFinalizer, shader);
    api.color(env, paint, highlight, 0, 0, 0, opacity, 0);
    return highlight;
}
