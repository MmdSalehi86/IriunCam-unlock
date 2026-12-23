package com.iriun.webcam;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.TextureView;
import android.view.View;

public class AutoFitTextureView extends TextureView {

    public int ratioWidth;
    public int ratioHeight;
    public boolean flipped;
    public int rotation;

    public AutoFitTextureView(Context context) {
        this(context, null);
    }

    public AutoFitTextureView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet, 0);
    }

    public void setAspectRatio(int width, int height) {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("Size cannot be negative.");
        }
        this.ratioWidth = width;
        this.ratioHeight = height;
        requestLayout();
    }

    @Override
    public final void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = View.MeasureSpec.getSize(widthMeasureSpec);
        int height = View.MeasureSpec.getSize(heightMeasureSpec);
        if (ratioWidth != 0 && ratioHeight != 0) {
            if (width < (height * ratioWidth) / ratioHeight) {
                height = (ratioHeight * width) / ratioWidth;
            } else {
                width = (ratioWidth * height) / ratioHeight;
            }
        }
        setMeasuredDimension(width, height);

        Matrix matrix = new Matrix();
        float fWidth = width;
        float fHeight = height;
        RectF viewRect = new RectF(0.0f, 0.0f, fWidth, fHeight);
        float centerX = viewRect.centerX();
        float centerY = viewRect.centerY();

        if (rotation == 1 || rotation == 3) {
            RectF bufferRect = new RectF(0.0f, 0.0f, ratioHeight, ratioWidth);
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY());
            if (width < height) {
                float inset = (fHeight - ((fWidth * fWidth) / fHeight)) / 2.0f;
                matrix.setRectToRect(new RectF(0.0f, inset, fWidth, fHeight - inset), bufferRect, Matrix.ScaleToFit.CENTER);
            } else {
                matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL);
            }
            float scale = Math.max(fHeight / ratioHeight, fWidth / ratioWidth);
            matrix.postScale(scale, flipped ? -scale : scale, centerX, centerY);
            matrix.postRotate((rotation - 2) * 90, centerX, centerY);
        } else if (rotation == 2) {
            float scaleY = (ratioHeight != 0) ? (float) (ratioWidth * ratioWidth) / (ratioHeight * ratioHeight) : 1.0f;
            matrix.postScale(flipped ? -1.0f : 1.0f, scaleY, centerX, centerY);
            matrix.postRotate(180.0f, centerX, centerY);
        } else {
            float scaleY = (ratioWidth > ratioHeight && ratioHeight != 0)
                    ? (float) (ratioWidth * ratioWidth) / (ratioHeight * ratioHeight)
                    : 1.0f;
            matrix.postScale(flipped ? -1.0f : 1.0f, scaleY, centerX, centerY);
        }
        setTransform(matrix);
    }

    @Override
    public final boolean performClick() {
        super.performClick();
        return true;
    }
}
