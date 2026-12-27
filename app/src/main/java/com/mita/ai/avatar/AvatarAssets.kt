package com.mita.ai.avatar

import android.content.Context
import java.io.File

/** The 3D model that ships inside the APK (Plana) and the working copy the engine loads from filesDir. */
object AvatarAssets {
    const val BUILTIN_NAME = "Plana (built-in)"
    private const val ASSET = "avatar/plana.glb"

    fun file(ctx: Context) = File(ctx.filesDir, "avatar.glb")

    /** Returns the model file, copying the built-in one on first start. */
    fun ensureDefault(ctx: Context): File {
        val f = file(ctx)
        if (!f.exists() || f.length() < 1024) copyBuiltIn(ctx, f)
        return f
    }

    fun resetToBuiltIn(ctx: Context): File { val f = file(ctx); copyBuiltIn(ctx, f); return f }

    private fun copyBuiltIn(ctx: Context, out: File) {
        ctx.assets.open(ASSET).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
    }
}
