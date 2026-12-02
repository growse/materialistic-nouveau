/*
 * Copyright (c) 2015 Ha Duy Trung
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
package com.growse.android.io.github.hidroh.materialistic.data

import android.content.Context
import android.webkit.WebSettings
import androidx.annotation.WorkerThread
import com.growse.android.io.github.hidroh.materialistic.di.DataModule
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Named
import net.dankito.readability4j.Readability4J
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import rx.Observable
import rx.Scheduler
import rx.functions.Action1
import rx.functions.Func1
import rx.schedulers.Schedulers

interface ReadabilityClient {
  fun interface Callback {
    fun onResponse(content: String?)
  }

  fun parse(itemId: String?, url: String?, callback: Callback)

  @WorkerThread fun parse(itemId: String?, url: String?)

  /**
   * Extracts an article on the device with Readability4J, a port of the Readability.js behind
   * Firefox's reader view. It replaced the Mercury parser service, which shut down.
   */
  class Impl
  @Inject
  constructor(
      private val cache: LocalCache,
      callFactory: Call.Factory,
      @param:ApplicationContext private val context: Context,
      @param:Named(DataModule.IO_THREAD) private val ioScheduler: Scheduler,
      @param:Named(DataModule.MAIN_THREAD) private val mainThreadScheduler: Scheduler,
  ) : ReadabilityClient {
    // the shared client leaves redirects to its callers; an article link often redirects
    private val callFactory: Call.Factory =
        (callFactory as? OkHttpClient)
            ?.newBuilder()
            ?.followRedirects(true)
            ?.followSslRedirects(true)
            ?.build() ?: callFactory

    override fun parse(itemId: String?, url: String?, callback: Callback) {
      Observable.defer<String?> { fromCache(itemId) }
          .subscribeOn(ioScheduler)
          .flatMap(
              Func1 { content: String? ->
                if (content != null) Observable.just(content) else fromNetwork(itemId, url)
              },
          )
          .map<String?>(
              Func1 { content: String? -> if (content == EMPTY_CONTENT) null else content },
          )
          .observeOn(mainThreadScheduler)
          .subscribe(Action1 { content: String? -> callback.onResponse(content) })
    }

    @WorkerThread
    override fun parse(itemId: String?, url: String?) {
      Observable.defer<String?> { fromCache(itemId) }
          .subscribeOn(Schedulers.immediate())
          .switchIfEmpty(fromNetwork(itemId, url))
          .map<String?>(
              Func1 { content: String? -> if (content == EMPTY_CONTENT) null else content },
          )
          .observeOn(Schedulers.immediate())
          .subscribe()
    }

    private fun fromNetwork(itemId: String?, url: String?): Observable<String?> {
      return Observable.fromCallable<String?> { extract(url) }
          .onErrorReturn(Func1 { null })
          .doOnNext(
              Action1 { content: String? ->
                // don't cache a failure: the page may extract next time
                if (!content.isNullOrEmpty()) cache.putReadability(itemId, content)
              },
          )
    }

    @WorkerThread
    private fun extract(url: String?): String? {
      if (url.isNullOrEmpty()) {
        return null
      }
      val request =
          Request.Builder()
              .url(url)
              // as the article tab's WebView would ask, so sites serve the same page
              .header("User-Agent", WebSettings.getDefaultUserAgent(context))
              .build()
      callFactory.newCall(request).execute().use { response ->
        val body = response.body
        if (!response.isSuccessful || !isHtml(body.contentType())) {
          return null
        }
        // a story can link to anything; don't pull a large file into memory to find no article
        if (body.contentLength() > MAX_BYTES) {
          return null
        }
        val source = body.source()
        if (source.request(MAX_BYTES + 1)) {
          return null
        }
        // after any redirects, so relative links and images resolve against the page served
        val baseUrl = response.request.url.toString()
        // with no charset in the header, jsoup reads it from a BOM or <meta>, as a browser would
        val document =
            Jsoup.parse(
                source.buffer.inputStream(),
                body.contentType()?.charset()?.name(),
                baseUrl,
            )
        val content = Readability4J(baseUrl, document).parse().content ?: return null
        // heading permalinks ("#", "¶") are noise once the site's styling is gone
        return Jsoup.parseBodyFragment(content)
            .apply {
              // only bare marks: an in-page link around an image or footnote number is content
              select("a[href^=#]")
                  .filter { it.children().isEmpty() && it.text().trim() in PERMALINK_MARKS }
                  .forEach { it.remove() }
            }
            .body()
            .html()
      }
    }

    private fun fromCache(itemId: String?): Observable<String?> {
      return Observable.just<String?>(cache.getReadability(itemId))
    }

    companion object {
      private const val EMPTY_CONTENT = "<div></div>"
      private const val MAX_BYTES = 5L * 1024 * 1024
      private val PERMALINK_MARKS = setOf("", "#", "¶", "§", "🔗")

      // a missing type is let through: some servers send HTML without one
      private fun isHtml(type: MediaType?): Boolean =
          type == null ||
              (type.type == "text" && type.subtype == "html") ||
              (type.type == "application" && type.subtype == "xhtml+xml")
    }
  }
}
