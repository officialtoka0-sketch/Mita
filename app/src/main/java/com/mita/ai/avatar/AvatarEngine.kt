package com.mita.ai.avatar

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.google.android.filament.*
import com.google.android.filament.Filament
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.tan

/**
 * Filament renderer for the avatar. One engine for the whole process; the output surface can be moved between the
 * in-app view and the overlay window (attach / detach). Must be used from the main thread.
 */
object AvatarEngine {
    private const val TAG = "AvatarEngine"
    private var engine: Engine? = null
    private lateinit var renderer: Renderer
    private lateinit var scene: Scene
    private lateinit var view: View
    private lateinit var camera: Camera
    private var cameraEntity = 0
    private var sun = 0
    private var fill = 0
    private var ibl: IndirectLight? = null
    private lateinit var assetLoader: AssetLoader
    private lateinit var resourceLoader: ResourceLoader
    private var asset: FilamentAsset? = null
    private var rig: AvatarRig? = null
    private var morph: MorphRig? = null
    private var rootRest = M4.identity()
    private var center = FloatArray(3); private var half = FloatArray(3)

    private var uiHelper: UiHelper? = null
    private var swapChain: SwapChain? = null
    private var textureView: TextureView? = null
    private var running = false
    private var lastNanos = 0L
    private var vw = 1; private var vh = 1

    val loaded = MutableStateFlow(false)
    @Volatile var frames = 0L; @Volatile var notReady = 0L; @Volatile var noSwap = 0L; @Volatile var beginFailed = 0L
    /** Human readable reason why the 3D view is not available (null = fine). */
    val error = MutableStateFlow<String?>(null)
    private var nativeReady = false
    private var appFiles: File? = null
    private val pendingFlag get() = File(appFiles ?: File("/data/local/tmp"), "filament_pending")

    /** Must be called once (Application.onCreate): enables the "crash-loop guard" for the native 3D engine. */
    fun init(ctx: Context) { appFiles = ctx.filesDir }

    /** A native abort cannot be caught: the flag file survives it, so the next start skips the 3D engine instead of crashing again. */
    private fun attempts(): Int = runCatching { pendingFlag.readText().trim().toInt() }.getOrDefault(0)
    fun guardTripped(): Boolean = appFiles != null && attempts() >= 2     // two unfinished starts in a row = native crash loop
    fun resetGuard() { runCatching { pendingFlag.delete() }; error.value = null }
    val report = MutableStateFlow("")
    /** width / height of the model, used to size the overlay window. */
    @Volatile var aspect = 0.55f; private set

    /** Filament's JNI libraries are NOT loaded automatically: without these two calls the first Engine call crashes. */
    private fun initNative() {
        if (nativeReady) return
        if (guardTripped()) throw IllegalStateException("3D-движок отключён: прошлый запуск рендера аварийно завершился (шейдеры/GPU). Нажми «Повторить», если хочешь попробовать снова.")
        runCatching { pendingFlag.parentFile?.mkdirs(); pendingFlag.writeText((attempts() + 1).toString()) }
        Filament.init()
        Gltfio.init()
        nativeReady = true
    }

    private fun ensure() {
        if (engine != null) return
        initNative()
        val e = Engine.create()
        engine = e
        renderer = e.createRenderer()
        scene = e.createScene()
        view = e.createView()
        cameraEntity = EntityManager.get().create()
        camera = e.createCamera(cameraEntity)
        view.scene = scene; view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        renderer.clearOptions = Renderer.ClearOptions().apply { clear = true }
        scene.skybox = null

        sun = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL).color(1f, 0.98f, 0.95f).intensity(45_000f).direction(0.3f, -0.5f, -1f).castShadows(false).build(e, sun)
        scene.addEntity(sun)
        fill = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL).color(0.8f, 0.85f, 1f).intensity(12_000f).direction(-0.6f, -0.2f, -0.7f).castShadows(false).build(e, fill)
        scene.addEntity(fill)
        ibl = IndirectLight.Builder().irradiance(1, floatArrayOf(1f, 1f, 1f)).intensity(14_000f).build(e)
        scene.indirectLight = ibl

        assetLoader = AssetLoader(e, UbershaderProvider(e), EntityManager.get())
        resourceLoader = ResourceLoader(e)
    }

    /** Loads (or reloads) the GLB. Blocks the main thread for a moment: show a progress indicator first. */
    fun loadGlb(file: File): Boolean {
        return try {
            ensure()
            val e = engine!!
            unload()
            val bytes = file.readBytes()
            val buf = ByteBuffer.allocateDirect(bytes.size).put(bytes); buf.flip()
            val a = assetLoader.createAsset(buf) ?: error("Filament could not parse the GLB")
            resourceLoader.loadResources(a)
            a.releaseSourceData()
            scene.addEntities(a.entities)
            asset = a
            val bb = a.boundingBox
            center = bb.center.copyOf(); half = bb.halfExtent.copyOf()
            aspect = (half[0].coerceAtLeast(half[2]) * 2f * 1.15f) / (half[1] * 2f * 1.08f)
            aspect = aspect.coerceIn(0.35f, 1.2f)
            rootRest = FloatArray(16).also { e.transformManager.getTransform(e.transformManager.getInstance(a.root), it) }
            rig = AvatarRig(e, a)
            morph = MorphRig(e, a, bytes)
            report.value = "Model: ${"%.2f".format(half[1] * 2)} units tall\n" + rig!!.report + morph!!.report
            Log.i(TAG, report.value)
            updateCamera()
            loaded.value = true
            error.value = null
            true
        } catch (t: Throwable) {
            Log.e(TAG, "loadGlb failed", t)
            report.value = "Load failed: ${t.message}"
            error.value = t.javaClass.simpleName + ": " + (t.message ?: "")
            if (t.message?.startsWith("3D-движок отключён") != true) runCatching { pendingFlag.delete() }   // a Java exception is not a native abort
            loaded.value = false
            false
        }
    }

    private fun unload() {
        val a = asset ?: return
        scene.removeEntities(a.entities)
        assetLoader.destroyAsset(a)
        asset = null; rig = null; morph = null; loaded.value = false
    }

    private fun updateCamera() {
        if (engine == null) return
        val fov = 30.0
        val halfH = half[1] * 1.08f
        val halfW = half[0].coerceAtLeast(half[2]) * 1.15f
        val a = vw.toFloat() / vh.toFloat()
        // fit both height and width
        val distH = halfH / tan(Math.toRadians(fov / 2)).toFloat()
        val distW = halfW / (tan(Math.toRadians(fov / 2)).toFloat() * a)
        val dist = maxOf(distH, distW)
        camera.setProjection(fov, a.toDouble(), (dist * 0.05).toDouble(), (dist * 20.0).toDouble(), Camera.Fov.VERTICAL)
        camera.lookAt(center[0].toDouble(), center[1].toDouble(), (center[2] + dist).toDouble(), center[0].toDouble(), center[1].toDouble(), center[2].toDouble(), 0.0, 1.0, 0.0)
    }

    fun attach(ctx: Context, tv: TextureView) {
        try { ensure() } catch (t: Throwable) { Log.e(TAG, "engine init failed", t); error.value = t.javaClass.simpleName + ": " + (t.message ?: ""); return }
        detach()
        textureView = tv
        val ui = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
        ui.isOpaque = false
        ui.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine?.destroySwapChain(it) }
                swapChain = engine?.createSwapChain(surface, ui.swapChainFlags)
            }
            override fun onDetachedFromSurface() {
                swapChain?.let { engine?.destroySwapChain(it); engine?.flushAndWait() }
                swapChain = null
            }
            override fun onResized(width: Int, height: Int) {
                vw = width.coerceAtLeast(1); vh = height.coerceAtLeast(1)
                view.viewport = Viewport(0, 0, vw, vh)
                updateCamera()
            }
        }
        ui.attachTo(tv)
        uiHelper = ui
        running = true
        lastNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCb)
    }

    fun detach() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCb)
        uiHelper?.let { runCatching { it.detach() } }
        uiHelper = null; textureView = null
        swapChain?.let { engine?.destroySwapChain(it); engine?.flushAndWait() }
        swapChain = null
    }

    val isAttached get() = textureView != null
    fun rigDebug(): String = "applied=${rig?.applied} " + (rig?.debug ?: "-") + " || " + (rig?.debug2 ?: "-")

    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            if (lastNanos != 0L && frameTimeNanos - lastNanos < 28_000_000L) return      // ~30 fps cap saves battery
            val dtN = if (lastNanos == 0L) 33_000_000L else frameTimeNanos - lastNanos
            lastNanos = frameTimeNanos
            val dt = (dtN / 1e9f).coerceAtMost(0.1f)
            val e = engine ?: return
            val ui = uiHelper
            if (ui == null || !ui.isReadyToRender) { notReady++; return }
            val sc = swapChain ?: run { noSwap++; return }
            val frame = Avatar.step(dt)
            val a = asset
            if (a != null) {
                rig?.apply(frame)
                morph?.apply(frame)
                // root: facing + scale (teleport/spin)
                val rot = Quat.axisAngle(Vec.Y, frame.rootYaw)
                val m = M4.mul(M4.compose(Vec.ZERO, rot, Vec(frame.rootScale, frame.rootScale, frame.rootScale)), rootRest)
                val tm = e.transformManager
                tm.setTransform(tm.getInstance(a.root), m)
            }
            if (renderer.beginFrame(sc, frameTimeNanos)) {
                renderer.render(view)
                renderer.endFrame()
                frames++
                if (frames == 90L) runCatching { pendingFlag.delete() }      // 3 seconds of stable rendering: the GPU path works
            } else beginFailed++
        }
    }
}
