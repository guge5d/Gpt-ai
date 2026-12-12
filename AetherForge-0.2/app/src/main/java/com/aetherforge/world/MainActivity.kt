package com.aetherforge.world

import android.app.Activity
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var renderer: WorldRenderer
    private lateinit var gl: GLSurfaceView
    private lateinit var hud: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val hudTask = object : Runnable {
        override fun run() {
            if (::renderer.isInitialized) hud.text = renderer.debugText()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = (4 or 1024 or 4096 or 512)
        renderer = WorldRenderer()
        gl = object : GLSurfaceView(this) {
            private var lastX = 0f
            private var lastY = 0f
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; return true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.x - lastX; val dy = e.y - lastY
                        renderer.orbit(dx * 0.35f, dy * 0.22f)
                        lastX = e.x; lastY = e.y
                        return true
                    }
                }
                return true
            }
        }.apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        val root = FrameLayout(this)
        root.addView(gl, FrameLayout.LayoutParams(-1, -1))
        hud = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFE8F4F2.toInt())
            setBackgroundColor(0xAA07131B.toInt())
            setPadding(18, 14, 18, 14)
            text = "AETHERFORGE // WORLD RUNTIME"
        }
        val hp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        hp.setMargins(18, 18, 18, 18)
        root.addView(hud, hp)
        val hint = TextView(this).apply {
            text = "DRAG TO ORBIT  •  PROCEDURAL OPEN WORLD"
            textSize = 10f
            setTextColor(0xFFD6E9E6.toInt())
            setBackgroundColor(0x7707131B)
            setPadding(14, 9, 14, 9)
        }
        val bp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bp.bottomMargin = 18
        root.addView(hint, bp)
        setContentView(root)
    }

    override fun onResume() { super.onResume(); if (::gl.isInitialized) gl.onResume(); handler.post(hudTask) }
    override fun onPause() { handler.removeCallbacks(hudTask); if (::gl.isInitialized) gl.onPause(); super.onPause() }
}

class WorldRenderer : GLSurfaceView.Renderer {
    @Volatile private var fps = 0f
    @Volatile private var frameMs = 0f
    @Volatile private var triangles = 0
    @Volatile private var vertexCount = 0
    @Volatile private var objectCount = 0
    @Volatile private var ready = false
    private var program = 0
    private var buffer = 0
    private var yaw = 0f
    private var pitch = 18f
    private var lastFrame = 0L
    private var frames = 0
    private var fpsStart = System.nanoTime()
    private var width = 1
    private var height = 1
    private val mvp = FloatArray(16)
    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val model = FloatArray(16)
    private var mvpLoc = 0
    private var posLoc = 0
    private var colorLoc = 0
    @Volatile private var gpuName = "Android GPU"
    private val data = ArrayList<Float>(900000)

    override fun onSurfaceCreated(glUnused: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
        gpuName = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER) ?: "Android GPU"
        android.opengl.GLES20.glClearColor(0.48f, 0.69f, 0.79f, 1f)
        android.opengl.GLES20.glEnable(android.opengl.GLES20.GL_DEPTH_TEST)
        val vs = """
            attribute vec3 aPosition;
            attribute vec3 aColor;
            uniform mat4 uMVP;
            varying vec3 vColor;
            void main(){ gl_Position=uMVP*vec4(aPosition,1.0); vColor=aColor; }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec3 vColor;
            void main(){ gl_FragColor=vec4(vColor,1.0); }
        """.trimIndent()
        program = link(vs, fs)
        posLoc = android.opengl.GLES20.glGetAttribLocation(program, "aPosition")
        colorLoc = android.opengl.GLES20.glGetAttribLocation(program, "aColor")
        mvpLoc = android.opengl.GLES20.glGetUniformLocation(program, "uMVP")
        buildWorld()
        val raw = java.nio.ByteBuffer.allocateDirect(data.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        data.forEach { raw.put(it) }; raw.position(0)
        val ids = IntArray(1); android.opengl.GLES20.glGenBuffers(1, ids, 0); buffer = ids[0]
        android.opengl.GLES20.glBindBuffer(android.opengl.GLES20.GL_ARRAY_BUFFER, buffer)
        android.opengl.GLES20.glBufferData(android.opengl.GLES20.GL_ARRAY_BUFFER, data.size * 4, raw, android.opengl.GLES20.GL_STATIC_DRAW)
        vertexCount = data.size / 6
        triangles = vertexCount / 3
        ready = true
    }

    private fun link(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = android.opengl.GLES20.glCreateShader(type)
            android.opengl.GLES20.glShaderSource(s, src); android.opengl.GLES20.glCompileShader(s)
            val ok = IntArray(1); android.opengl.GLES20.glGetShaderiv(s, android.opengl.GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException(android.opengl.GLES20.glGetShaderInfoLog(s))
            return s
        }
        val p = android.opengl.GLES20.glCreateProgram()
        android.opengl.GLES20.glAttachShader(p, shader(android.opengl.GLES20.GL_VERTEX_SHADER, vs))
        android.opengl.GLES20.glAttachShader(p, shader(android.opengl.GLES20.GL_FRAGMENT_SHADER, fs))
        android.opengl.GLES20.glLinkProgram(p)
        val ok = IntArray(1); android.opengl.GLES20.glGetProgramiv(p, android.opengl.GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException(android.opengl.GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun v(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float) {
        data.add(x); data.add(y); data.add(z); data.add(r); data.add(g); data.add(b)
    }
    private fun tri(a: FloatArray, b: FloatArray, c: FloatArray, col: FloatArray) {
        v(a[0],a[1],a[2],col[0],col[1],col[2]); v(b[0],b[1],b[2],col[0],col[1],col[2]); v(c[0],c[1],c[2],col[0],col[1],col[2])
    }
    private fun quad(a: FloatArray,b: FloatArray,c: FloatArray,d: FloatArray,col: FloatArray) { tri(a,b,c,col); tri(a,c,d,col) }
    private fun heightAt(x: Float, z: Float): Float {
        val ridge = 5.5f * kotlin.math.exp(-((z + 42f) * (z + 42f)) / 1500f)
        val hills = 1.25f * kotlin.math.sin(x * .075f) * kotlin.math.cos(z * .061f) + .65f * kotlin.math.sin((x + z) * .13f)
        val valley = -1.6f * kotlin.math.exp(-((x - 5f) * (x - 5f) + (z + 5f) * (z + 5f)) / 380f)
        return ridge + hills + valley
    }
    private fun buildWorld() {
        val n = 74; val size = 150f; val step = size / n
        for (iz in 0 until n) for (ix in 0 until n) {
            val x0 = -size/2 + ix*step; val x1=x0+step
            val z0 = -size/2 + iz*step; val z1=z0+step
            val y00=heightAt(x0,z0); val y10=heightAt(x1,z0); val y11=heightAt(x1,z1); val y01=heightAt(x0,z1)
            val h=(y00+y10+y11+y01)*.25f
            val c=when { h>3.3f -> floatArrayOf(.48f,.51f,.48f); h<-.15f -> floatArrayOf(.19f,.43f,.35f); else -> floatArrayOf(.31f,.53f,.36f) }
            quad(floatArrayOf(x0,y00,z0),floatArrayOf(x1,y10,z0),floatArrayOf(x1,y11,z1),floatArrayOf(x0,y01,z1),c)
        }
        // distant layered mountain peaks
        for (i in 0..9) {
            val x=-58f+i*13f; val z=-52f-(i%3)*5f; val base=heightAt(x,z)+1f
            cone(x,base,z,8f+(i%4)*2f,17f+(i%3)*4f,floatArrayOf(.36f,.43f,.48f),12)
            cone(x,base+2f,z,5.2f,12f,floatArrayOf(.68f,.72f,.70f),12)
        }
        // forest clusters, trunks and layered canopies
        for (i in 0 until 105) {
            val x=((i*37)%139-69).toFloat(); val z=((i*61)%139-69).toFloat()
            if (kotlin.math.abs(x)<13 && z>-25 && z<17) continue
            val y=heightAt(x,z)
            cylinder(x,y,z,.22f,2.5f,floatArrayOf(.28f,.19f,.12f),7)
            cone(x,y+1.2f,z,1.35f,3.8f,if(i%5==0) floatArrayOf(.16f,.43f,.36f) else floatArrayOf(.13f,.34f,.29f),7)
            cone(x,y+2.35f,z,.95f,2.7f,floatArrayOf(.19f,.48f,.39f),7)
        }
        // orange giant mushroom landmark
        val mx=-12f; val mz=-4f; val my=heightAt(mx,mz)
        cylinder(mx,my,mz,.75f,7f,floatArrayOf(.78f,.72f,.58f),12)
        sphere(mx,my+7.2f,mz,5.2f,1.9f,floatArrayOf(.95f,.39f,.14f),18,10)
        // futuristic valley observatory and bridge
        box(13f,heightAt(13f,4f)+2f,4f,8f,4f,7f,floatArrayOf(.48f,.65f,.68f))
        box(13f,heightAt(13f,4f)+4.8f,4f,5f,.45f,4.8f,floatArrayOf(.77f,.84f,.82f))
        for(i in -4..4) box(13f+i*1.7f,heightAt(13f,4f)+.35f,13f,1.1f,.25f,1.1f,floatArrayOf(.47f,.59f,.62f))
        // waterfall curtain and turquoise pool
        val wy=heightAt(-25f,-19f)
        quad(floatArrayOf(-25f,wy+10f,-19f),floatArrayOf(-21f,wy+10f,-19f),floatArrayOf(-21f,wy-1f,-19f),floatArrayOf(-25f,wy-1f,-19f),floatArrayOf(.35f,.75f,.82f))
        box(-23f,wy-1.4f,-14f,11f,.18f,9f,floatArrayOf(.18f,.59f,.65f))
        // luminous pink floating life forms
        for(i in 0..6) sphere(-7f+i*3.2f,8f+(i%3)*1.4f,-18f-(i%2)*4f,.75f,.55f,floatArrayOf(.94f,.58f,.82f),10,7)
        // sunlight orb
        sphere(31f,29f,-66f,4f,4f,floatArrayOf(1f,.84f,.52f),16,10)
        objectCount = 1 + 10 + 105*3 + 2 + 2 + 9 + 2 + 7 + 1
    }
    private fun box(x:Float,y:Float,z:Float,sx:Float,sy:Float,sz:Float,c:FloatArray) {
        val a=floatArrayOf(x-sx/2,y-sy/2,z-sz/2); val b=floatArrayOf(x+sx/2,y-sy/2,z-sz/2)
        val d=floatArrayOf(x-sx/2,y+sy/2,z-sz/2); val e=floatArrayOf(x+sx/2,y+sy/2,z-sz/2)
        val f=floatArrayOf(x-sx/2,y-sy/2,z+sz/2); val g=floatArrayOf(x+sx/2,y-sy/2,z+sz/2)
        val h=floatArrayOf(x-sx/2,y+sy/2,z+sz/2); val j=floatArrayOf(x+sx/2,y+sy/2,z+sz/2)
        quad(a,b,e,d,c); quad(g,f,h,j,c); quad(f,a,d,h,c); quad(b,g,j,e,c); quad(d,e,j,h,c); quad(f,g,b,a,c)
    }
    private fun cone(x:Float,y:Float,z:Float,r:Float,h:Float,c:FloatArray,segments:Int) {
        val top=floatArrayOf(x,y+h,z)
        for(i in 0 until segments) {
            val a=i.toFloat()*2f*Math.PI.toFloat()/segments; val b=(i+1).toFloat()*2f*Math.PI.toFloat()/segments
            tri(top,floatArrayOf(x+r*kotlin.math.cos(a.toDouble()).toFloat(),y,z+r*kotlin.math.sin(a.toDouble()).toFloat()),floatArrayOf(x+r*kotlin.math.cos(b.toDouble()).toFloat(),y,z+r*kotlin.math.sin(b.toDouble()).toFloat()),c)
        }
    }
    private fun cylinder(x:Float,y:Float,z:Float,r:Float,h:Float,c:FloatArray,segments:Int) {
        for(i in 0 until segments) {
            val a=i.toFloat()*2f*Math.PI.toFloat()/segments; val b=(i+1).toFloat()*2f*Math.PI.toFloat()/segments
            val p0=floatArrayOf(x+r*kotlin.math.cos(a.toDouble()).toFloat(),y,z+r*kotlin.math.sin(a.toDouble()).toFloat())
            val p1=floatArrayOf(x+r*kotlin.math.cos(b.toDouble()).toFloat(),y,z+r*kotlin.math.sin(b.toDouble()).toFloat())
            val p2=floatArrayOf(p1[0],y+h,p1[2]); val p3=floatArrayOf(p0[0],y+h,p0[2])
            quad(p0,p1,p2,p3,c)
        }
    }
    private fun sphere(x:Float,y:Float,z:Float,rx:Float,ry:Float,c:FloatArray,lon:Int,lat:Int) {
        for(j in 0 until lat) for(i in 0 until lon) {
            fun p(u:Float,vv:Float):FloatArray { val a=u*2f*Math.PI.toFloat(); val b=vv*Math.PI.toFloat(); return floatArrayOf(x+rx*kotlin.math.sin(b.toDouble()).toFloat()*kotlin.math.cos(a.toDouble()).toFloat(),y+ry*kotlin.math.cos(b.toDouble()).toFloat(),z+rx*kotlin.math.sin(b.toDouble()).toFloat()*kotlin.math.sin(a.toDouble()).toFloat()) }
            val u0=i.toFloat()/lon; val u1=(i+1f)/lon; val v0=j.toFloat()/lat; val v1=(j+1f)/lat
            quad(p(u0,v0),p(u1,v0),p(u1,v1),p(u0,v1),c)
        }
    }
    fun orbit(dx:Float,dy:Float) { yaw += dx; pitch = (pitch+dy).coerceIn(5f,55f) }
    override fun onSurfaceChanged(glUnused: javax.microedition.khronos.opengles.GL10?, w:Int,h:Int) {
        width=w; height=h.coerceAtLeast(1); android.opengl.GLES20.glViewport(0,0,w,h)
        android.opengl.Matrix.perspectiveM(projection,0,55f,w.toFloat()/height,0.1f,350f)
    }
    override fun onDrawFrame(glUnused: javax.microedition.khronos.opengles.GL10?) {
        val now=System.nanoTime(); if(lastFrame!=0L) frameMs=(now-lastFrame)/1_000_000f; lastFrame=now
        frames++; val elapsed=now-fpsStart
        if(elapsed>=1_000_000_000L){ fps=frames*1_000_000_000f/elapsed; frames=0; fpsStart=now }
        android.opengl.GLES20.glClear(android.opengl.GLES20.GL_COLOR_BUFFER_BIT or android.opengl.GLES20.GL_DEPTH_BUFFER_BIT)
        if(!ready) return
        val rad=Math.toRadians(yaw.toDouble()).toFloat(); val dist=76f
        val cx=kotlin.math.sin(rad)*dist; val cz=kotlin.math.cos(rad)*dist
        android.opengl.Matrix.setLookAtM(view,0,cx,35f+pitch*.45f,cz,0f,2f,-8f,0f,1f,0f)
        android.opengl.Matrix.multiplyMM(mvp,0,projection,0,view,0)
        android.opengl.GLES20.glUseProgram(program)
        android.opengl.GLES20.glBindBuffer(android.opengl.GLES20.GL_ARRAY_BUFFER,buffer)
        android.opengl.GLES20.glEnableVertexAttribArray(posLoc); android.opengl.GLES20.glEnableVertexAttribArray(colorLoc)
        android.opengl.GLES20.glVertexAttribPointer(posLoc,3,android.opengl.GLES20.GL_FLOAT,false,24,0)
        android.opengl.GLES20.glVertexAttribPointer(colorLoc,3,android.opengl.GLES20.GL_FLOAT,false,24,12)
        android.opengl.GLES20.glUniformMatrix4fv(mvpLoc,1,false,mvp,0)
        android.opengl.GLES20.glDrawArrays(android.opengl.GLES20.GL_TRIANGLES,0,vertexCount)
        android.opengl.GLES20.glDisableVertexAttribArray(posLoc); android.opengl.GLES20.glDisableVertexAttribArray(colorLoc)
    }
    fun debugText(): String = String.format(Locale.US,
        "AETHERFORGE  /  WORLD 0.2.0\nRENDERER   OpenGL ES 2.0\nGPU        %s\nFPS        %.1f   FRAME %.2f ms\nRES        %d x %d\nDRAW CALLS 1   TRIANGLES %,d\nVERTICES   %,d   OBJECTS %d\nWORLD      150m x 150m  /  1 terrain chunk\nPIPELINE   vertex-color / depth-test\nCAMERA     orbit / perspective\nSTATUS     %s",
        gpuName,fps,frameMs,width,height,triangles,vertexCount,objectCount,if(ready) "RUNNING" else "LOADING")
}
