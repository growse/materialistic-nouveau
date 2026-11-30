/*
 * Copyright 2015 The Android Open Source Project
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
package com.growse.android.io.github.hidroh.materialistic.ui

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton

class FabAwareScrollBehavior(context: Context, attrs: AttributeSet?) :
    AppBarLayout.ScrollingViewBehavior(context, attrs) {
  override fun layoutDependsOn(
      parent: CoordinatorLayout,
      child: View,
      dependency: View,
  ): Boolean {
    return super.layoutDependsOn(parent, child, dependency) || dependency is FloatingActionButton
  }

  /**
   * Leaves the app bar where the reader put it when a view below asks to be shown whole. The
   * article WebView asks as a tap focuses it, and a comment's text as it regains focus; the app bar
   * answered by collapsing, though nothing had scrolled.
   */
  override fun onRequestChildRectangleOnScreen(
      coordinatorLayout: CoordinatorLayout,
      child: View,
      rectangle: Rect,
      immediate: Boolean,
  ): Boolean = false

  override fun onStartNestedScroll(
      coordinatorLayout: CoordinatorLayout,
      child: View,
      directTargetChild: View,
      target: View,
      axes: Int,
      type: Int,
  ): Boolean {
    // Ensure we react to vertical scrolling
    return axes == ViewCompat.SCROLL_AXIS_VERTICAL ||
        super.onStartNestedScroll(
            coordinatorLayout,
            child,
            directTargetChild,
            target,
            axes,
            type,
        )
  }

  override fun onNestedScroll(
      coordinatorLayout: CoordinatorLayout,
      child: View,
      target: View,
      dxConsumed: Int,
      dyConsumed: Int,
      dxUnconsumed: Int,
      dyUnconsumed: Int,
      type: Int,
  ) {
    super.onNestedScroll(
        coordinatorLayout,
        child,
        target,
        dxConsumed,
        dyConsumed,
        dxUnconsumed,
        dyUnconsumed,
        type,
    )
    if (dyConsumed > 0) {
      // User scrolled down -> hide the FAB
      val dependencies = coordinatorLayout.getDependencies(child)
      for (view in dependencies) {
        if (view is FloatingActionButton) {
          view.hide()
        }
      }
    } else if (dyConsumed < 0) {
      // User scrolled up -> show the FAB
      val dependencies = coordinatorLayout.getDependencies(child)
      for (view in dependencies) {
        if (view is FloatingActionButton && HIDDEN != view.tag) {
          view.show()
        }
      }
    }
  }

  companion object {
    @JvmField val HIDDEN: Any = Any()
  }
}
