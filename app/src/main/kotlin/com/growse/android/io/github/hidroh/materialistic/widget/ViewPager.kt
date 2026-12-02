/*
 * Copyright (c) 2016 Ha Duy Trung
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.growse.android.io.github.hidroh.materialistic.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.viewpager.widget.ViewPager

class ViewPager @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ViewPager(context, attrs) {
  private var swipeEnabled = true

  private var downX = 0f

  override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
    if (!swipeEnabled || ev == null) return false
    when (ev.actionMasked) {
      MotionEvent.ACTION_DOWN -> downX = ev.x
      MotionEvent.ACTION_MOVE -> if (!hasPageToward(ev.x - downX)) return false
    }
    return super.onInterceptTouchEvent(ev)
  }

  /**
   * Whether a drag by [dx] leads to another page. One that doesn't is left to the content, such as
   * a comment dragged aside: the pager's slop is the larger, so on a quick flick it would otherwise
   * claim the drag first, only to show its edge.
   */
  private fun hasPageToward(dx: Float): Boolean =
      when {
        dx > 0 -> currentItem > 0
        dx < 0 -> currentItem < (adapter?.count ?: 0) - 1
        else -> true
      }

  fun setSwipeEnabled(enabled: Boolean) {
    swipeEnabled = enabled
  }
}
