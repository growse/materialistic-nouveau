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
package com.growse.android.io.github.hidroh.materialistic.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.growse.android.io.github.hidroh.materialistic.util.AppUtils.urlEquals

open class WebView
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : WebView(context, attrs, defStyleAttr) {
  private val mClient = HistoryWebViewClient()
  var mPendingUrl: String? = null
  var mPendingHtml: String? = null

  private val scrollConsumed = IntArray(2)
  private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
  private var downRawY = 0f
  private var lastRawY = 0f
  private var webViewY = 0f
  private var offsetY = 0f
  private var dragging = false

  init {
    super.setWebViewClient(mClient)
    isNestedScrollingEnabled = true
  }

  /**
   * Offers vertical drags to nested scrolling parents (the collapsing app bar) before scrolling web
   * content, so this view can have a fixed height instead of sitting in a scroll view. A
   * wrap_content WebView gets no real viewport height, which breaks pages sized with vh units.
   */
  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(ev: MotionEvent): Boolean {
    if (!isNestedScrollingEnabled) {
      return super.onTouchEvent(ev)
    }
    val event = MotionEvent.obtain(ev)
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        lastRawY = event.rawY
        downRawY = lastRawY
        webViewY = event.y
        offsetY = 0f
        dragging = false
        startNestedScroll(SCROLL_AXIS_VERTICAL)
      }
      MotionEvent.ACTION_MOVE -> {
        if (!dragging && Math.abs(event.rawY - downRawY) > touchSlop) {
          dragging = true
        }
        if (dragging) {
          // positive when content should move up, i.e. finger moving up
          var dy = Math.round(lastRawY - event.rawY)
          lastRawY -= dy
          if (dispatchNestedPreScroll(0, dy, scrollConsumed, null)) {
            dy -= scrollConsumed[1]
          }
          // feed web content only the part of the drag the parents did not consume
          webViewY -= dy
          offsetY = webViewY - event.y
          event.offsetLocation(0f, offsetY)
          val handled = super.onTouchEvent(event)
          // past the page's edges, let parents (the app bar expanding at the top) take the rest
          val unconsumed = if (dy != 0 && !canScrollVertically(dy)) dy else 0
          dispatchNestedScroll(0, dy - unconsumed, 0, unconsumed, null)
          event.recycle()
          return handled
        }
        webViewY = event.y + offsetY
      }
      MotionEvent.ACTION_UP,
      MotionEvent.ACTION_CANCEL -> stopNestedScroll()
    }
    event.offsetLocation(0f, offsetY)
    val handled = super.onTouchEvent(event)
    event.recycle()
    return handled
  }

  override fun setWebViewClient(client: WebViewClient) {
    mClient.wrap(client)
  }

  // Chromium sizes a wrap_content web view from the content height it reports after drawing.
  // Measured near zero while a page loads, it can fail to draw at all, never report the height,
  // and so never grow: clipped or blank text. Floor the height at minimumHeight, so there is
  // always room to draw; taller content still wraps.
  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    val mode = MeasureSpec.getMode(heightMeasureSpec)
    if (mode == MeasureSpec.EXACTLY || measuredHeight >= minimumHeight) {
      return
    }
    val floor =
        if (mode == MeasureSpec.AT_MOST)
            minOf(minimumHeight, MeasureSpec.getSize(heightMeasureSpec))
        else minimumHeight
    setMeasuredDimension(measuredWidth, maxOf(measuredHeight, floor))
  }

  override fun canGoBack(): Boolean {
    return TextUtils.isEmpty(mPendingUrl) && super.canGoBack()
  }

  open fun reloadUrl(url: String) {
    if (progress < 100) {
      stopLoading() // this will fire onPageFinished for current URL
    }
    mPendingUrl = url
    loadUrl(BLANK) // clear current web resources, load pending URL upon onPageFinished
  }

  fun reloadHtml(html: String?) {
    mPendingHtml = html
    reloadUrl(FILE)
  }

  /**
   * Loads [url] straight over what's showing. Unlike [reloadUrl], which loads a blank page first,
   * the current page stays painted until the new one draws, so switching doesn't flash.
   */
  open fun swapUrl(url: String) {
    if (progress < 100) {
      stopLoading()
    }
    mPendingUrl = url // history is cleared once it has loaded, as after a reload
    mPendingHtml = null
    super.loadUrl(url)
  }

  /** [swapUrl] for [html], at the root the reload path also gives it. */
  fun swapHtml(html: String) {
    if (progress < 100) {
      stopLoading()
    }
    mPendingUrl = FILE
    mPendingHtml = null
    loadDataWithBaseURL(FILE, html, "text/html", "UTF-8", FILE)
  }

  internal class HistoryWebViewClient : WebViewClient() {
    private var mClient: WebViewClient? = null

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
      super.onPageStarted(view, url, favicon)
      if (TextUtils.equals(url, BLANK)) {
        view.pageUp(
            true,
        ) // only between pages: on a swap it jumped the old page before the new drew
      }
      val webView = view as com.growse.android.io.github.hidroh.materialistic.web.WebView
      if (urlEquals(url, webView.mPendingUrl)) {
        view.visibility = VISIBLE
      }
      if (mClient != null) {
        mClient!!.onPageStarted(view, url, favicon)
      }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
      super.onPageFinished(view, url)
      val webView = view as com.growse.android.io.github.hidroh.materialistic.web.WebView
      if (TextUtils.equals(url, BLANK)) { // has pending reload, open corresponding URL
        if (!TextUtils.isEmpty(webView.mPendingHtml)) {
          view.loadDataWithBaseURL(
              webView.mPendingUrl,
              webView.mPendingHtml!!,
              "text/html",
              "UTF-8",
              webView.mPendingUrl,
          )
        } else {
          view.loadUrl(webView.mPendingUrl!!)
        }
      } else if (
          !TextUtils.isEmpty(webView.mPendingUrl) && TextUtils.equals(url, webView.mPendingUrl)
      ) { // reload done, clear history
        webView.mPendingUrl = null
        webView.mPendingHtml = null
        view.clearHistory()
      }
      if (mClient != null) {
        mClient!!.onPageFinished(view, url)
      }
    }

    @Deprecated("Deprecated in Java")
    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
      return if (mClient != null)
          mClient!!.shouldInterceptRequest(
              view,
              url,
          )
      else super.shouldInterceptRequest(view, url)
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
      return if (mClient != null)
          mClient!!.shouldInterceptRequest(
              view,
              request,
          )
      else super.shouldInterceptRequest(view, request)
    }

    fun wrap(client: WebViewClient?) {
      mClient = client
    }
  }

  companion object {
    const val BLANK: String = "about:blank"
    const val FILE: String = "file:///"
  }
}
