package com.aetherforge.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import com.aetherforge.worldgen.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class WorldSurface(context: Context) : GLSurfaceView(context) {
    private val engine = WorldRenderer(context.applicationContext)
    init {
        setEGLContextClientVersion(3)
        setRenderer(engine)
        renderMode = RENDERMODE_CONTINUOUSLY
    }
    fun toggleCamera() { engine.firstPerson = !engine.firstPerson }
    fun resetPlayer() { engine.playerX = 0f; engine.playerZ = 0f; engine.yaw = 0f }
    fun setMove(x: Float, z: Float) { engine.moveX = x; engine.moveZ = z }
    fun rotateLook(dx: Float, dy: Float) { engine.yaw += dx * 0.004f; engine.pitch = (engine.pitch + dy * 0.003f).coerceIn(-0.35f, 0.55f) }
    fun statusLine() = if (engine.firstPerson) "AETHERFORGE 0.4  •  第一人称  •  SEED 20261212" else "AETHERFORGE 0.4  •  第三人称  •  SEED 20261212"
}

private class WorldRenderer(private val appContext: Context) : GLSurfaceView.Renderer {
    private val generator = WorldGenerator(WorldSeed(20261212L))
    private var program = 0
    private var mvpLoc = 0
    private var lightLoc = 0
    private var textureLoc = 0
    private var vertexCount = 0
    private var vbo = IntArray(1)
    private var vao = IntArray(1)
    private var groundTexture = IntArray(1)
    @Volatile private var pendingGroundBitmap: Bitmap? = null
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    @Volatile var playerX = 0f
    @Volatile var playerZ = 0f
    @Volatile var yaw = 0f
    @Volatile var pitch = 0f
    @Volatile var moveX = 0f
    @Volatile var moveZ = 0f
    @Volatile var firstPerson = false
    private var lastTime = System.nanoTime()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.48f, 0.68f, 0.79f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        program = link(VS, FS)
        mvpLoc = GLES30.glGetUniformLocation(program, "uMvp")
        lightLoc = GLES30.glGetUniformLocation(program, "uLight")
        textureLoc = GLES30.glGetUniformLocation(program, "uGround")
        val data = buildWorld()
        vertexCount = data.size / 6
        GLES30.glGenBuffers(1, vbo, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        val buffer = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(data).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glBindVertexArray(0)
        GLES30.glGenTextures(1, groundTexture, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, groundTexture[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        uploadFallbackTexture()
        loadPolyHavenGroundTexture()
    }

    private fun uploadFallbackTexture() {
        val size = 128
        val pixels = IntArray(size * size)
        var s = 0x1234ABCD
        for (i in pixels.indices) {
            s = s * 1664525 + 1013904223
            val n = (s ushr 24) and 31
            val r = 78 + n; val g = 91 + n; val b = 54 + n / 2
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, groundTexture[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bitmap.recycle()
    }

    private fun loadPolyHavenGroundTexture() {
        Thread {
            try {
                val api = URL("https://api.polyhaven.com/files/forest_floor").openConnection() as HttpURLConnection
                api.connectTimeout = 9000; api.readTimeout = 12000
                api.setRequestProperty("User-Agent", "AetherForge-Android-Engine/0.4")
                val json = JSONObject(api.inputStream.bufferedReader().use { it.readText() })
                api.disconnect()
                val imageUrl = findTextureUrl(json) ?: return@Thread
                val conn = URL(imageUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 9000; conn.readTimeout = 15000
                val bitmap = BitmapFactory.decodeStream(conn.inputStream)
                conn.disconnect()
                if (bitmap != null) {
                    pendingGroundBitmap?.recycle()
                    pendingGroundBitmap = bitmap
                }
            } catch (_: Exception) { /* Offline fallback texture remains available. */ }
        }.start()
    }

    private fun findTextureUrl(obj: JSONObject): String? {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            if (value is JSONObject) {
                val url = value.optString("url", "")
                val k = key.lowercase()
                if (url.startsWith("https://") && (k.contains("diff") || k.contains("albedo") || k.contains("basecolor"))) return url
                val nested = findTextureUrl(value)
                if (nested != null) return nested
            }
        }
        return null
    }

    private fun buildWorld(): FloatArray {
        val out = ArrayList<Float>(2400000)
        val chunkSize = generator.config.chunkSizeMeters
        // 4 m terrain sampling (twice the previous linear detail); world-space sampling keeps chunk seams deterministic.
        val step = 4
        val side = chunkSize / step
        for (cz in -4..3) for (cx in -4..3) {
            val originX = cx * chunkSize
            val originZ = cz * chunkSize
            for (z in 0 until side) for (x in 0 until side) {
                val x0 = (originX + x * step).toFloat()
                val z0 = (originZ + z * step).toFloat()
                val x1 = x0 + step; val z1 = z0 + step
                val h00 = generator.heightAt(x0.toDouble(),z0.toDouble()).toFloat()
                val h10 = generator.heightAt(x1.toDouble(),z0.toDouble()).toFloat()
                val h01 = generator.heightAt(x0.toDouble(),z1.toDouble()).toFloat()
                val h11 = generator.heightAt(x1.toDouble(),z1.toDouble()).toFloat()
                val a = floatArrayOf(x0,h00,z0); val b = floatArrayOf(x1,h10,z0)
                val d = floatArrayOf(x0,h01,z1); val e = floatArrayOf(x1,h11,z1)
                triangleSmooth(out,a,d,b); triangleSmooth(out,b,d,e)
            }
        }
        // Vegetation remains deterministic; denser terrain sampling makes the ground profile less faceted.
        for (z in -44..43) for (x in -44..43) {
            for (tree in generator.vegetationInCell(x,z)) {
                val wx=tree.xMeters.toFloat(); val wz=tree.zMeters.toFloat()
                val h=generator.heightAt(tree.xMeters,tree.zMeters).toFloat()
                val scale=tree.scale.toFloat()
                val green=if(tree.species=="flower_cluster") 0.78f else 0.38f
                val trunk=floatArrayOf(0.22f,0.14f,0.08f); val leaf=floatArrayOf(0.10f,green,0.16f)
                val top=floatArrayOf(wx,h+5.0f*scale,wz)
                val left=floatArrayOf(wx-1.3f*scale,h+1.8f*scale,wz)
                val right=floatArrayOf(wx+1.3f*scale,h+1.8f*scale,wz)
                val back=floatArrayOf(wx,h+1.8f*scale,wz+1.3f*scale)
                triangle(out,top,left,right,leaf); triangle(out,top,right,back,leaf); triangle(out,top,back,left,leaf)
                val p0=floatArrayOf(wx-0.22f,h,wz); val p1=floatArrayOf(wx+0.22f,h,wz)
                val p2=floatArrayOf(wx+0.22f,h+2.1f*scale,wz); val p3=floatArrayOf(wx-0.22f,h+2.1f*scale,wz)
                triangle(out,p0,p1,p2,trunk); triangle(out,p0,p2,p3,trunk)
            }
        }
        return out.toFloatArray()
    }

    private fun smoothNormal(x: Float, z: Float): FloatArray {
        val e = 1.5f
        val dx = (generator.heightAt((x+e).toDouble(),z.toDouble()) - generator.heightAt((x-e).toDouble(),z.toDouble())).toFloat()
        val dz = (generator.heightAt(x.toDouble(),(z+e).toDouble()) - generator.heightAt(x.toDouble(),(z-e).toDouble())).toFloat()
        val nx = -dx; val ny = (2f*e.toFloat()); val nz = -dz
        val len = sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f)
        return floatArrayOf(nx/len,ny/len,nz/len)
    }

    private fun triangleSmooth(out: MutableList<Float>, a: FloatArray,b: FloatArray,c: FloatArray) {
        for(p in arrayOf(a,b,c)) {
            val n=smoothNormal(p[0],p[2])
            out.add(p[0]);out.add(p[1]);out.add(p[2]);out.add(n[0]);out.add(n[1]);out.add(n[2])
        }
    }
    private fun triangle(out: MutableList<Float>, a: FloatArray,b: FloatArray,c: FloatArray,color: FloatArray) {
        val ux=b[0]-a[0]; val uy=b[1]-a[1]; val uz=b[2]-a[2]
        val vx=c[0]-a[0]; val vy=c[1]-a[1]; val vz=c[2]-a[2]
        var nx=uy*vz-uz*vy; var ny=uz*vx-ux*vz; var nz=ux*vy-uy*vx
        val len=sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f)
        nx/=len; ny/=len; nz/=len
        for(p in arrayOf(a,b,c)) { out.add(p[0]);out.add(p[1]);out.add(p[2]);out.add(nx);out.add(ny);out.add(nz) }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0,0,width,height)
        Matrix.perspectiveM(projection,0,62f,width.toFloat()/height.coerceAtLeast(1),0.1f,2600f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now=System.nanoTime()
        val dt=((now-lastTime)/1e9).toFloat().coerceAtMost(0.05f); lastTime=now
        val forward=moveZ*dt*34f; val side=moveX*dt*34f
        playerX += (sin(yaw)*forward + cos(yaw)*side)
        playerZ += (cos(yaw)*forward - sin(yaw)*side)
        val ground=generator.heightAt(playerX.toDouble(),playerZ.toDouble()).toFloat()
        val eyeX:Float; val eyeY:Float; val eyeZ:Float
        val targetX:Float; val targetY:Float; val targetZ:Float
        if(firstPerson) {
            eyeX=playerX; eyeY=ground+2f; eyeZ=playerZ
            targetX=eyeX+sin(yaw); targetY=eyeY+pitch; targetZ=eyeZ+cos(yaw)
        } else {
            eyeX=playerX-sin(yaw)*13f; eyeY=ground+7f+pitch*8f; eyeZ=playerZ-cos(yaw)*13f
            targetX=playerX; targetY=ground+2.5f; targetZ=playerZ
        }
        Matrix.setLookAtM(view,0,eyeX,eyeY,eyeZ,targetX,targetY,targetZ,0f,1f,0f)
        Matrix.multiplyMM(vp,0,projection,0,view,0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val loadedBitmap = pendingGroundBitmap
        if (loadedBitmap != null) {
            pendingGroundBitmap = null
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, groundTexture[0])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, loadedBitmap, 0)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            loadedBitmap.recycle()
        }
        GLES30.glUseProgram(program)
        Matrix.setIdentityM(model,0); Matrix.multiplyMM(mvp,0,vp,0,model,0)
        GLES30.glUniformMatrix4fv(mvpLoc,1,false,mvp,0)
        GLES30.glUniform3f(lightLoc,-0.35f,0.86f,0.28f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,groundTexture[0])
        GLES30.glUniform1i(textureLoc,0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES,0,vertexCount)
        GLES30.glBindVertexArray(0)
    }

    private fun link(vs:String,fs:String):Int {
        fun shader(type:Int,src:String):Int {
            val id=GLES30.glCreateShader(type); GLES30.glShaderSource(id,src); GLES30.glCompileShader(id)
            val status=IntArray(1); GLES30.glGetShaderiv(id,GLES30.GL_COMPILE_STATUS,status,0)
            check(status[0]!=0) { GLES30.glGetShaderInfoLog(id) }; return id
        }
        val v=shader(GLES30.GL_VERTEX_SHADER,vs); val f=shader(GLES30.GL_FRAGMENT_SHADER,fs)
        val p=GLES30.glCreateProgram(); GLES30.glAttachShader(p,v); GLES30.glAttachShader(p,f)
        GLES30.glBindAttribLocation(p,0,"aPosition"); GLES30.glBindAttribLocation(p,1,"aNormal")
        GLES30.glLinkProgram(p); val status=IntArray(1); GLES30.glGetProgramiv(p,GLES30.GL_LINK_STATUS,status,0)
        check(status[0]!=0) { GLES30.glGetProgramInfoLog(p) }
        GLES30.glDeleteShader(v); GLES30.glDeleteShader(f); return p
    }

    companion object {
        private const val VS = """#version 300 es
            precision highp float;
            layout(location=0) in vec3 aPosition;
            layout(location=1) in vec3 aNormal;
            uniform mat4 uMvp;
            out vec3 vNormal;
            out vec3 vWorldPos;
            void main(){ gl_Position=uMvp*vec4(aPosition,1.0); vNormal=aNormal; vWorldPos=aPosition; }
        """
        private const val FS = """#version 300 es
            precision highp float;
            in vec3 vNormal;
            in vec3 vWorldPos;
            uniform vec3 uLight;
            uniform sampler2D uGround;
            out vec4 fragColor;
            void main(){
                vec3 n=normalize(vNormal);
                float diffuse=max(dot(n,normalize(uLight)),0.0);
                float hemi=0.48+0.22*n.y;
                vec2 uv=vWorldPos.xz*0.12;
                vec3 ground=texture(uGround,uv).rgb;
                float slope=1.0-smoothstep(0.52,0.88,n.y);
                vec3 rock=vec3(0.30,0.31,0.27);
                vec3 base=mix(ground,rock,slope*0.72);
                float variation=0.94+0.06*sin(vWorldPos.x*0.17+vWorldPos.z*0.13);
                vec3 lit=base*variation*(hemi+diffuse*0.70);
                float fog=clamp((gl_FragCoord.z-0.90)*5.0,0.0,0.58);
                vec3 sky=vec3(0.53,0.70,0.79);
                fragColor=vec4(mix(lit,sky,fog),1.0);
            }
        """
    }
}
