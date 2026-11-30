// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.app.Activity
import android.graphics.Rect
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import com.ichi2.anki.databinding.IncludeFloatingAddButtonBinding

/**
 * Shared floating add menu: same layout, slide-to-select interaction and animations
 * for every host page, with page-specific actions supplied by [onClick].
 */
class FloatingAddMenuController(
    private val activity: Activity,
    private val binding: IncludeFloatingAddButtonBinding,
    private val hidden: Set<Int> = emptySet(),
    private val onClick: (View) -> Unit,
) {
    private var open = false
    private var target: View? = null
    private var downX = 0f
    private var downY = 0f
    private var pressRunnable: Runnable? = null

    private val menuButtons: List<View>
        get() =
            listOf(
                binding.addBrowserButton,
                binding.addStatsButton,
                binding.addSettingsButton,
                binding.addHelpButton,
                binding.addSharedButton,
                binding.addFilteredDeckButton,
                binding.addDeckButton,
                binding.addKnowledgeButton,
            ).filter { it.id !in hidden }

    init {
        binding.fabMain.isExtended = false
        binding.fabMain.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    target = null
                    open = false
                    clearHighlight()
                    val runnable =
                        Runnable {
                            if (!open) {
                                open = true
                                show()
                                binding.fabMain.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        }
                    pressRunnable = runnable
                    view.postDelayed(runnable, 220)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!open) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        val threshold = 10 * view.resources.displayMetrics.density
                        if (dx * dx + dy * dy > threshold * threshold) {
                            pressRunnable?.let { view.removeCallbacks(it) }
                            open = true
                            show()
                        }
                    }
                    if (open) updateTarget(event.rawX, event.rawY)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    pressRunnable?.let { view.removeCallbacks(it) }
                    pressRunnable = null
                    if (!open) {
                        show()
                    } else {
                        val selected = target
                        target = null
                        clearHighlight()
                        close()
                        if (selected != null) onClick(selected)
                    }
                    open = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressRunnable?.let { view.removeCallbacks(it) }
                    pressRunnable = null
                    if (open) close()
                    open = false
                    target = null
                    clearHighlight()
                    true
                }
                else -> false
            }
        }
        binding.fabMain.setOnClickListener {
            if (open) {
                close()
                open = false
            } else {
                show()
                open = true
            }
        }
        binding.fabBGLayout.setOnClickListener {
            close()
            open = false
        }
        menuButtons.forEach { button ->
            button.setOnClickListener {
                close()
                open = false
                onClick(button)
            }
        }
    }

    fun show() {
        val raise = 16 * activity.resources.displayMetrics.density
        binding.fabBGLayout.visibility = View.VISIBLE
        binding.fabMain.setText("＋")
        binding.fabLinearLayout.animate().translationY(-raise).duration = 120
        menuButtons.forEach {
            it.visibility = View.VISIBLE
            it.animate().translationY(0f).alpha(1f).duration = 120
        }
    }

    fun close() {
        binding.fabBGLayout.visibility = View.GONE
        binding.fabLinearLayout.animate().translationY(0f).duration = 120
        menuButtons.forEach {
            it.animate().translationY(120f).alpha(0f).duration = 100
            it.visibility = View.GONE
        }
        binding.fabMain.setText("＋")
    }

    private fun updateTarget(
        rawX: Float,
        rawY: Float,
    ) {
        val location = IntArray(2)
        var found: View? = null
        for (button in menuButtons) {
            if (button.visibility != View.VISIBLE) continue
            button.getLocationOnScreen(location)
            val rect = Rect(location[0], location[1], location[0] + button.width, location[1] + button.height)
            if (rect.contains(rawX.toInt(), rawY.toInt())) {
                found = button
                break
            }
        }
        if (found === target) return
        clearHighlight()
        target = found
        if (found != null) {
            found.animate().scaleX(1.07f).scaleY(1.07f).duration = 80
            binding.fabMain.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun clearHighlight() {
        menuButtons.forEach { it.animate().scaleX(1f).scaleY(1f).duration = 80 }
    }
}
