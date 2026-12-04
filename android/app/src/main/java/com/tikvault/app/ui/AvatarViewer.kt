package com.tikvault.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.view.Window
import coil.load
import com.tikvault.app.databinding.DialogAvatarViewerBinding
import java.io.File
import kotlin.math.abs

/**
 * Full-screen creator avatar viewer with pinch-zoom, pan and double-tap zoom.
 * Tap the photo (when zoomed out) or the ✕ button to close.
 */
object AvatarViewer {

    fun show(
        context: Context,
        avatarFile: File?,
        nickname: String,
        handle: String,
        onDismiss: (() -> Unit)? = null
    ) {
        if (avatarFile == null || !avatarFile.exists() || avatarFile.length() == 0L) return

        val binding = DialogAvatarViewerBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        binding.viewerImage.load(avatarFile)
        binding.viewerNickname.text = nickname
        binding.viewerHandle.text = handle

        val image = binding.viewerImage
        val minScale = 1f
        val maxScale = 5f
        var scale = minScale

        fun applyScale() {
            image.scaleX = scale
            image.scaleY = scale
            if (abs(scale - minScale) < 0.01f) {
                image.translationX = 0f
                image.translationY = 0f
            }
        }

        fun clampTranslation() {
            val maxX = (image.width * (scale - 1f)) / 2f
            val maxY = (image.height * (scale - 1f)) / 2f
            image.translationX = image.translationX.coerceIn(-maxX, maxX)
            image.translationY = image.translationY.coerceIn(-maxY, maxY)
        }

        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    scale = (scale * detector.scaleFactor).coerceIn(minScale, maxScale)
                    applyScale()
                    clampTranslation()
                    return true
                }
            }
        )

        val tapDetector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (scale <= minScale + 0.01f) {
                        dialog.dismiss()
                    } else {
                        scale = minScale
                        applyScale()
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    scale = if (scale > minScale + 0.01f) minScale else 2.5f
                    applyScale()
                    clampTranslation()
                    return true
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float
                ): Boolean {
                    if (scale > minScale + 0.01f) {
                        image.translationX -= distanceX
                        image.translationY -= distanceY
                        clampTranslation()
                        return true
                    }
                    return false
                }
            }
        )

        image.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (!scaleDetector.isInProgress) tapDetector.onTouchEvent(event)
            true
        }

        binding.viewerCloseBtn.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        dialog.show()
    }
}
