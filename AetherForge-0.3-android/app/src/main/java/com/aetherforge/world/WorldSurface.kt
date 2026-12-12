package com.aetherforge.world

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import com.aetherforge.worldgen.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import android.opengl.GLES30
import android.opengl.Matrix
import kotlin.math.*

class WorldSurface(context: Context) : GLSurfaceView(context) {
    private val engine = WorldRenderer()
    private var lastX = 0f
    private var lastY = 0f
    init {
        setEGLContextClientVersion(3)
        setRenderer(engine)
        renderMode = RENDERMODE_CONTINUOUSLY
    }
    fun toggleCamera() { engine.firstPerson = !engine.firstPerson }
    fun resetPlayer() { engine.playerX = 0f; engine.playerZ = 0f; engine.yaw = 0f }
    fun setMove(x: Float, z: Float) { engine.moveX = x; engine.moveZ = z }
    fun statusLine() = if (engine.firstPerson) "AETHERFORGE 0.3  •  第一人称  •  SEED 20261212" else "AETHERFORGE 0.3  •  第三人称  •  SEED 20261212"
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX; val dy = e.y - lastY
                engine.yaw += dx * 0.004f
                engine.pitch = (engine.pitch + dy * 0.003f).coerceIn(-0.35f, 0.55f)
                lastX = e.x; lastY = e.y
                return true
            }
        }
        return true
    }
}

private class WorldRenderer : GLSurfaceView.Renderer {
    private val generator = WorldGenerator(WorldSeed(20261212L))
    private var program = 0
    private var mvpLoc = 0
    private var modelLoc = 0
    private var lightLoc = 0
    private var vertexCount = 0
    private var vbo = IntArray(1)
    private var vao = IntArray(1)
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
        modelLoc = GLES30.glGetUniformLocation(program, "uModel")
        lightLoc = GLES30.glGetUniformLocation(program, "uLight")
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
    }

    private fun buildWorld(): FloatArray {
        val out = ArrayList<Float>(900000)
        val chunkSize = generator.config.chunkSizeMeters
        // The complete 1 km core is generated from the seed. A 3x3 near-field is uploaded;
        // chunk streaming expands this resident window as the player approaches its edge.
        for (cz in -4..3) for (cx in -4..3) {
            val originX = cx * chunkSize
            val originZ = cz * chunkSize
            val step = 8
            val side = chunkSize / step
            for (z in 0 until side) for (x in 0 until side) {
                val x0 = (originX + x * step).toDouble()
                val z0 = (originZ + z * step).toDouble()
                val x1 = x0 + step; val z1 = z0 + step
                val h00 = generator.heightAt(x0,z0).toFloat()
                val h10 = generator.heightAt(x1,z0).toFloat()
                val h01 = generator.heightAt(x0,z1).toFloat()
                val h11 = generator.heightAt(x1,z1).toFloat()
                val c = generator.climateAt((x0+x1)*0.5,(z0+z1)*0.5)
                val forest = (c.biomeWeights[Biome.TEMPERATE_FOREST] ?: 0.0).toFloat()
                val wet = (c.biomeWeights[Biome.WETLAND] ?: 0.0).toFloat()
                val alpine = (c.biomeWeights[Biome.ALPINE] ?: 0.0).toFloat()
                val color = floatArrayOf(0.20f + wet*0.03f, 0.31f + forest*0.18f - alpine*0.10f, 0.17f + wet*0.06f)
                val a = floatArrayOf(originX+x*step.toFloat(),h00,originZ+z*step.toFloat())
                val b = floatArrayOf(originX+(x+1)*step.toFloat(),h10,originZ+z*step.toFloat())
                val d = floatArrayOf(originX+x*step.toFloat(),h01,originZ+(z+1)*step.toFloat())
                val e = floatArrayOf(originX+(x+1)*step.toFloat(),h11,originZ+(z+1)*step.toFloat())
                triangle(out,a,d,b,color); triangle(out,b,d,e,color)
            }
        }
        // Seeded vegetation points, rendered as low-poly trunk/canopy proxies.
        for (z in -44..43) for (x in -44..43) {
            for (tree in generator.vegetationInCell(x,z)) {
                val wx=tree.xMeters.toFloat(); val wz=tree.zMeters.toFloat()
                val h=generator.heightAt(tree.xMeters,tree.zMeters).toFloat()
                val scale=tree.scale.toFloat()
                val green=if(tree.species=="flower_cluster") 0.78f else 0.38f
                val trunk=floatArrayOf(0.22f,0.14f,0.08f)
                val leaf=floatArrayOf(0.10f,green,0.16f)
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

    private fun triangle(out: MutableList<Float>, a: FloatArray,b: FloatArray,c: FloatArray,color: FloatArray) {
        val ux=b[0]-a[0]; val uy=b[1]-a[1]; val uz=b[2]-a[2]
        val vx=c[0]-a[0]; val vy=c[1]-a[1]; val vz=c[2]-a[2]
        var nx=uy*vz-uz*vy; var ny=uz*vx-ux*vz; var nz=ux*vy-uy*vx
        val len=sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f)
        nx/=len; ny/=len; nz/=len
        for(p in arrayOf(a,b,c)) {
            out.add(p[0]);out.add(p[1]);out.add(p[2]);out.add(nx);out.add(ny);out.add(nz)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0,0,width,height)
        Matrix.perspectiveM(projection,0,62f,width.toFloat()/height.coerceAtLeast(1),0.1f,2600f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now=System.nanoTime()
        val dt=((now-lastTime)/1e9).toFloat().coerceAtMost(0.05f); lastTime=now
        val forward=moveZ*dt*34f
        val side=moveX*dt*34f
        playerX += (sin(yaw)*forward + cos(yaw)*side)
        playerZ += (cos(yaw)*forward - sin(yaw)*side)
        val ground=generator.heightAt(playerX.toDouble(),playerZ.toDouble()).toFloat()
        val eyeX:Float; val eyeY:Float; val eyeZ:Float
        val targetX:Float; val targetY:Float; val targetZ:Float
        if(firstPerson) {
            eyeX=playerX; eyeY=ground+2.0f; eyeZ=playerZ
            targetX=eyeX+sin(yaw); targetY=eyeY+pitch; targetZ=eyeZ+cos(yaw)
        } else {
            eyeX=playerX-sin(yaw)*13f; eyeY=ground+7f+pitch*8f; eyeZ=playerZ-cos(yaw)*13f
            targetX=playerX; targetY=ground+2.5f; targetZ=playerZ
        }
        Matrix.setLookAtM(view,0,eyeX,eyeY,eyeZ,targetX,targetY,targetZ,0f,1f,0f)
        Matrix.multiplyMM(vp,0,projection,0,view,0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        Matrix.setIdentityM(model,0)
        Matrix.multiplyMM(mvp,0,vp,0,model,0)
        GLES30.glUniformMatrix4fv(mvpLoc,1,false,mvp,0)
        GLES30.glUniformMatrix4fv(modelLoc,1,false,model,0)
        GLES30.glUniform3f(lightLoc,-0.35f,0.86f,0.28f)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES,0,vertexCount)
        GLES30.glBindVertexArray(0)
    }

    private fun link(vs:String,fs:String):Int {
        fun shader(type:Int,src:String):Int {
            val id=GLES30.glCreateShader(type); GLES30.glShaderSource(id,src); GLES30.glCompileShader(id)
            val status=IntArray(1); GLES30.glGetShaderiv(id,GLES30.GL_COMPILE_STATUS,status,0)
            check(status[0]!=0) { GLES30.glGetShaderInfoLog(id) }
            return id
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
            out float vHeight;
            void main(){ gl_Position=uMvp*vec4(aPosition,1.0); vNormal=aNormal; vHeight=aPosition.y; }
        """
        private const val FS = """#version 300 es
            precision highp float;
            in vec3 vNormal;
            in float vHeight;
            uniform vec3 uLight;
            out vec4 fragColor;
            void main(){
                float diffuse=max(dot(normalize(vNormal),normalize(uLight)),0.0);
                float hemi=0.48+0.22*normalize(vNormal).y;
                vec3 base=vec3(0.20,0.34,0.18);
                vec3 lit=base*(hemi+diffuse*0.62);
                float fog=clamp((gl_FragCoord.z-0.90)*5.0,0.0,0.58);
                vec3 sky=vec3(0.53,0.70,0.79);
                fragColor=vec4(mix(lit,sky,fog),1.0);
            }
        """
    }
}
