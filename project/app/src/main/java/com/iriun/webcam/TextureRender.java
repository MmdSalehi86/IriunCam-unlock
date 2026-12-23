package com.iriun.webcam;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.util.Log;
import android.util.Size;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class TextureRender implements SurfaceTexture.OnFrameAvailableListener {

    private static final String TAG = "TextureRender";

    private static final String VERTEX_SHADER =
            "uniform mat4 uMVPMatrix;\n" +
            "uniform mat4 uSTMatrix;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTextureCoord;\n" +
            "varying vec2 vTextureCoord;\n" +
            "void main() {\n" +
            "    gl_Position = uMVPMatrix * aPosition;\n" +
            "    vTextureCoord = (uSTMatrix * aTextureCoord).xy;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER_OES =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTextureCoord;\n" +
            "uniform samplerExternalOES sTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(sTexture, vTextureCoord);\n" +
            "}\n";

    private static final String FRAGMENT_SHADER_2D =
            "precision mediump float;\n" +
            "varying vec2 vTextureCoord;\n" +
            "uniform sampler2D sTexture;\n" +
            "uniform float alpha;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(sTexture, vTextureCoord);\n" +
            "    gl_FragColor.a = gl_FragColor.a * alpha;\n" +
            "}\n";

    private final FloatBuffer triangleVertices;
    private final float[] mvpMatrix = new float[16];
    private final float[] overlayMvpMatrix = new float[16];
    private final float[] stMatrix = new float[16];
    private final float[] identityMatrix = new float[16];

    private final int programOes;
    private final int program2d;
    private final int textureOesId;
    private final int watermarkTextureId;
    private final int placeholderTextureId;

    private final int uMVPMatrixOes;
    private final int uSTMatrixOes;
    private final int aPositionOes;
    private final int aTextureOes;

    private final int uMVPMatrix2d;
    private final int uSTMatrix2d;
    private final int aPosition2d;
    private final int aTexture2d;
    private final int uAlpha2d;

    private float aspectRatio = 1.0f;

    public SurfaceTexture surfaceTexture;
    private final Object frameSyncObject = new Object();
    private boolean frameAvailable;

    public TextureRender(Size size, Bitmap watermark, Bitmap placeholder) {
        triangleVertices = ByteBuffer.allocateDirect(80)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        triangleVertices.put(new float[]{
                -1.0f, -1.0f, 0.0f, 0.0f, 0.0f,
                 1.0f, -1.0f, 0.0f, 1.0f, 0.0f,
                -1.0f,  1.0f, 0.0f, 0.0f, 1.0f,
                 1.0f,  1.0f, 0.0f, 1.0f, 1.0f
        }).position(0);

        Matrix.setIdentityM(mvpMatrix, 0);
        Matrix.setIdentityM(stMatrix, 0);

        programOes = createProgram(FRAGMENT_SHADER_OES);
        if (programOes == 0) {
            throw new RuntimeException("failed creating OES program");
        }
        program2d = createProgram(FRAGMENT_SHADER_2D);
        if (program2d == 0) {
            throw new RuntimeException("failed creating 2D program");
        }

        aPositionOes = checkLocation(GLES20.glGetAttribLocation(programOes, "aPosition"));
        aTextureOes = checkLocation(GLES20.glGetAttribLocation(programOes, "aTextureCoord"));
        uMVPMatrixOes = checkLocation(GLES20.glGetUniformLocation(programOes, "uMVPMatrix"));
        uSTMatrixOes = checkLocation(GLES20.glGetUniformLocation(programOes, "uSTMatrix"));

        aPosition2d = checkLocation(GLES20.glGetAttribLocation(program2d, "aPosition"));
        aTexture2d = checkLocation(GLES20.glGetAttribLocation(program2d, "aTextureCoord"));
        uMVPMatrix2d = checkLocation(GLES20.glGetUniformLocation(program2d, "uMVPMatrix"));
        uSTMatrix2d = checkLocation(GLES20.glGetUniformLocation(program2d, "uSTMatrix"));
        uAlpha2d = checkLocation(GLES20.glGetUniformLocation(program2d, "alpha"));

        int[] textures = new int[4];
        GLES20.glGenTextures(4, textures, 0);

        textureOesId = textures[0];
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureOesId);
        checkGlError();
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        checkGlError();

        watermarkTextureId = textures[1];
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, watermarkTextureId);
        GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        if (watermark != null) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, watermark, 0);
        }
        checkGlError();

        if (placeholder != null) {
            placeholderTextureId = textures[2];
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, placeholderTextureId);
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, placeholder, 0);
            checkGlError();
        } else {
            placeholderTextureId = 0;
        }

        surfaceTexture = new SurfaceTexture(textureOesId);
        surfaceTexture.setDefaultBufferSize(size.getWidth(), size.getHeight());
        surfaceTexture.setOnFrameAvailableListener(this);
    }

    public boolean awaitNewImage() {
        synchronized (frameSyncObject) {
            if (!frameAvailable) {
                try {
                    frameSyncObject.wait(100L);
                } catch (InterruptedException e) {
                    return false;
                }
                if (!frameAvailable) {
                    return false;
                }
            }
            frameAvailable = false;
        }
        checkGlError();
        try {
            surfaceTexture.updateTexImage();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public void updateTransform(Size outputSize, int rotation, boolean flip) {
        aspectRatio = (float) outputSize.getHeight() / (float) outputSize.getWidth();
        Matrix.setIdentityM(mvpMatrix, 0);
        if ((Math.abs(rotation) == 90 || Math.abs(rotation) == 270) && aspectRatio > 1.0f) {
            Matrix.rotateM(mvpMatrix, 0, rotation, 0.0f, 0.0f, 1.0f);
            float scale = (float) (outputSize.getHeight() * outputSize.getHeight())
                    / (float) (outputSize.getWidth() * outputSize.getWidth());
            if (flip) {
                scale = -scale;
            }
            Matrix.scaleM(mvpMatrix, 0, 1.0f, scale, 1.0f);
            return;
        }
        if ((rotation == 0 || rotation == 180 || rotation == -180) && aspectRatio < 1.0f) {
            float scale = (float) (outputSize.getWidth() * outputSize.getWidth())
                    / (float) (outputSize.getHeight() * outputSize.getHeight());
            Matrix.scaleM(mvpMatrix, 0, 1.0f, scale, 1.0f);
        }
        if (flip) {
            Matrix.scaleM(mvpMatrix, 0, -1.0f, 1.0f, 1.0f);
        }
        Matrix.rotateM(mvpMatrix, 0, rotation, 0.0f, 0.0f, 1.0f);
    }

    public void drawFrame(Size outputSize, float watermarkAlpha) {
        checkGlError();
        surfaceTexture.getTransformMatrix(stMatrix);

        if (placeholderTextureId != 0) {
            GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            GLES20.glUseProgram(program2d);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, placeholderTextureId);
            triangleVertices.position(0);
            GLES20.glVertexAttribPointer(aPosition2d, 3, GLES20.GL_FLOAT, false, 20, triangleVertices);
            GLES20.glEnableVertexAttribArray(aPosition2d);
            triangleVertices.position(3);
            GLES20.glVertexAttribPointer(aTexture2d, 2, GLES20.GL_FLOAT, false, 20, triangleVertices);
            GLES20.glEnableVertexAttribArray(aTexture2d);
            Matrix.setIdentityM(overlayMvpMatrix, 0);
            Matrix.scaleM(overlayMvpMatrix, 0, aspectRatio * 0.5f, -0.5f, 1.0f);
            GLES20.glUniformMatrix4fv(uMVPMatrix2d, 1, false, overlayMvpMatrix, 0);
            Matrix.setIdentityM(identityMatrix, 0);
            GLES20.glUniformMatrix4fv(uSTMatrix2d, 1, false, identityMatrix, 0);
            GLES20.glUniform1f(uAlpha2d, 1.0f);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            return;
        }

        GLES20.glClearColor(0.0f, 1.0f, 0.0f, 1.0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glUseProgram(programOes);
        checkGlError();
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureOesId);
        triangleVertices.position(0);
        GLES20.glVertexAttribPointer(aPositionOes, 3, GLES20.GL_FLOAT, false, 20, triangleVertices);
        GLES20.glEnableVertexAttribArray(aPositionOes);
        triangleVertices.position(3);
        GLES20.glVertexAttribPointer(aTextureOes, 2, GLES20.GL_FLOAT, false, 20, triangleVertices);
        GLES20.glEnableVertexAttribArray(aTextureOes);
        GLES20.glUniformMatrix4fv(uMVPMatrixOes, 1, false, mvpMatrix, 0);
        GLES20.glUniformMatrix4fv(uSTMatrixOes, 1, false, stMatrix, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        checkGlError();
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);

        if (watermarkAlpha > 0.0f) {
            GLES20.glUseProgram(program2d);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, watermarkTextureId);
            triangleVertices.position(0);
            GLES20.glVertexAttribPointer(aPosition2d, 3, GLES20.GL_FLOAT, false, 20, triangleVertices);
            GLES20.glEnableVertexAttribArray(aPosition2d);
            triangleVertices.position(3);
            GLES20.glVertexAttribPointer(aTexture2d, 2, GLES20.GL_FLOAT, false, 20, triangleVertices);
            GLES20.glEnableVertexAttribArray(aTexture2d);
            Matrix.setIdentityM(overlayMvpMatrix, 0);
            float scaleX = (outputSize.getHeight() * 0.14f) / outputSize.getWidth();
            Matrix.translateM(overlayMvpMatrix, 0,
                    -1.0f + scaleX + ((outputSize.getHeight() * 0.1f) / outputSize.getWidth()),
                    -0.76f, 0.0f);
            Matrix.scaleM(overlayMvpMatrix, 0, scaleX, -0.14f, 1.0f);
            GLES20.glUniformMatrix4fv(uMVPMatrix2d, 1, false, overlayMvpMatrix, 0);
            Matrix.setIdentityM(identityMatrix, 0);
            GLES20.glUniformMatrix4fv(uSTMatrix2d, 1, false, identityMatrix, 0);
            GLES20.glUniform1f(uAlpha2d, watermarkAlpha);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            checkGlError();
        }
    }

    public void release() {
        if (surfaceTexture != null) {
            surfaceTexture.release();
            surfaceTexture = null;
        }
    }

    @Override
    public void onFrameAvailable(SurfaceTexture st) {
        synchronized (frameSyncObject) {
            frameAvailable = true;
            frameSyncObject.notifyAll();
        }
    }

    private static void checkGlError() {
        int err = GLES20.glGetError();
        if (err != GLES20.GL_NO_ERROR) {
            Log.e(TAG, "GL error: 0x" + Integer.toHexString(err));
        }
    }

    private static int checkLocation(int loc) {
        if (loc < 0) {
            throw new RuntimeException("Unable to locate shader attribute/uniform");
        }
        return loc;
    }

    private static int createProgram(String fragmentSource) {
        int vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        if (vertexShader == 0) {
            return 0;
        }
        int pixelShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource);
        if (pixelShader == 0) {
            return 0;
        }
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vertexShader);
        GLES20.glAttachShader(program, pixelShader);
        GLES20.glLinkProgram(program);
        int[] linkStatus = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0);
        if (linkStatus[0] != GLES20.GL_TRUE) {
            GLES20.glDeleteProgram(program);
            return 0;
        }
        return program;
    }

    private static int loadShader(int shaderType, String source) {
        int shader = GLES20.glCreateShader(shaderType);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] compiled = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }
}
