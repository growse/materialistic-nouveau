package com.growse.android.io.github.hidroh.materialistic.item

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.os.SystemClock
import android.view.ViewPropertyAnimator
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator

/**
 * Animates a thread being toggled as one block: the comments below it slide together over the
 * replies, revealing or covering the whole thread at once. Only a toggle the reader started,
 * [arm]ed just before, animates; comments loading in and expanding by themselves land in one frame,
 * since animating those overlapped rows and left gaps.
 */
class ThreadSlideAnimator : SimpleItemAnimator() {
  private var armedAt = 0L
  private val pendingMoves = mutableListOf<RecyclerView.ViewHolder>()
  private val pendingRemoves = mutableListOf<RecyclerView.ViewHolder>()
  private val running = mutableMapOf<RecyclerView.ViewHolder, ViewPropertyAnimator>()
  private val interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f) // fast out, slow in

  init {
    supportsChangeAnimations = false
  }

  /** Animates the layout change the next toggle makes. */
  fun arm() {
    armedAt = SystemClock.uptimeMillis()
  }

  private val armed: Boolean
    get() = SystemClock.uptimeMillis() - armedAt < ARM_WINDOW_MILLIS

  override fun animateRemove(holder: RecyclerView.ViewHolder): Boolean {
    if (!armed) {
      dispatchRemoveFinished(holder)
      return false
    }
    pendingRemoves += holder
    return true
  }

  override fun animateAdd(holder: RecyclerView.ViewHolder): Boolean {
    // added replies sit in place, uncovered as the rows below slide away
    dispatchAddFinished(holder)
    return false
  }

  override fun animateMove(
      holder: RecyclerView.ViewHolder,
      fromX: Int,
      fromY: Int,
      toX: Int,
      toY: Int,
  ): Boolean {
    val view = holder.itemView
    val startY = fromY + view.translationY.toInt()
    endAnimation(holder)
    val deltaY = toY - startY
    if (!armed || deltaY == 0) {
      view.translationY = 0f // a cancelled slide may have left it partway
      dispatchMoveFinished(holder)
      return false
    }
    view.translationY = -deltaY.toFloat()
    pendingMoves += holder
    return true
  }

  /**
   * A row swiped aside to toggle its replies gets a fresh holder: ItemTouchHelper only puts a
   * swiped view back once it leaves the list, so updating it in place left it stuck aside.
   */
  override fun canReuseUpdatedViewHolder(
      viewHolder: RecyclerView.ViewHolder,
      payloads: MutableList<Any>,
  ): Boolean =
      viewHolder.itemView.translationX == 0f &&
          super.canReuseUpdatedViewHolder(viewHolder, payloads)

  override fun animateChange(
      oldHolder: RecyclerView.ViewHolder,
      newHolder: RecyclerView.ViewHolder?,
      fromLeft: Int,
      fromTop: Int,
      toLeft: Int,
      toTop: Int,
  ): Boolean {
    dispatchChangeFinished(oldHolder, true)
    if (newHolder != null && newHolder !== oldHolder) {
      newHolder.itemView.translationX = 0f // a recycled view may still be swiped aside
      dispatchChangeFinished(newHolder, false)
    }
    return false
  }

  override fun runPendingAnimations() {
    armedAt = 0L
    val moves = pendingMoves.toList()
    val removes = pendingRemoves.toList()
    pendingMoves.clear()
    pendingRemoves.clear()
    for (holder in moves) {
      val view = holder.itemView
      dispatchMoveStarting(holder)
      // above the replies they slide over
      view.translationZ = view.resources.displayMetrics.density
      start(holder, view.animate().translationY(0f)) {
        view.translationZ = 0f
        dispatchMoveFinished(holder)
      }
    }
    for (holder in removes) {
      val view = holder.itemView
      dispatchRemoveStarting(holder)
      // fades while the rows below slide up over it
      start(holder, view.animate().alpha(0f)) {
        view.alpha = 1f
        dispatchRemoveFinished(holder)
      }
    }
  }

  private fun start(
      holder: RecyclerView.ViewHolder,
      animator: ViewPropertyAnimator,
      onEnd: () -> Unit,
  ) {
    running[holder] = animator
    animator
        .setDuration(DURATION_MILLIS)
        .setInterpolator(interpolator)
        .setListener(
            object : AnimatorListenerAdapter() {
              override fun onAnimationEnd(animation: Animator) {
                animator.setListener(null)
                if (running.remove(holder) != null) {
                  onEnd()
                  if (!isRunning) {
                    dispatchAnimationsFinished()
                  }
                }
              }
            },
        )
        .start()
  }

  override fun endAnimation(item: RecyclerView.ViewHolder) {
    running[item]?.let {
      it.cancel() // stops where it is: put the row back where it belongs
      item.itemView.translationY = 0f
      item.itemView.alpha = 1f
    }
    if (pendingMoves.remove(item)) {
      item.itemView.translationY = 0f
      dispatchMoveFinished(item)
    }
    if (pendingRemoves.remove(item)) {
      dispatchRemoveFinished(item)
    }
  }

  override fun endAnimations() {
    running.keys.toList().forEach { endAnimation(it) }
    pendingMoves.toList().forEach { endAnimation(it) }
    pendingRemoves.toList().forEach { endAnimation(it) }
    dispatchAnimationsFinished()
  }

  override fun isRunning(): Boolean =
      running.isNotEmpty() || pendingMoves.isNotEmpty() || pendingRemoves.isNotEmpty()

  companion object {
    private const val DURATION_MILLIS = 180L
    private const val ARM_WINDOW_MILLIS = 500L
  }
}
