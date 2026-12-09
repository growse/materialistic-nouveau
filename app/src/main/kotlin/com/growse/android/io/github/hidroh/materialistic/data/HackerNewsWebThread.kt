package com.growse.android.io.github.hidroh.materialistic.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import androidx.annotation.VisibleForTesting
import androidx.annotation.WorkerThread
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Call
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * Loads a comment thread from its page on news.ycombinator.com, in HN's own order, in one request
 * rather than one API request per comment. Huge threads span pages, which follow a couple of
 * seconds apart: HN answers rapid page requests with 503s. Gives null whenever the page can't be
 * used (rate limited, an error, markup it no longer recognises), so callers fall back to the API.
 *
 * Requests carry no login cookie, so every reader gets the same page; voting and replying keep
 * their own path.
 */
@Singleton
class HackerNewsWebThread
@Inject
constructor(
    private val callFactory: Call.Factory,
    @param:ApplicationContext private val context: Context,
) {
  /**
   * A comment as its page shows it; [kids] are its replies in the page's order. [kidsComplete] is
   * false when its replies may carry on past the last page fetched, so [kids] may be short.
   */
  data class Comment(
      val id: Long,
      val parent: Long,
      val by: String?,
      val time: Long,
      val text: String?,
      val dead: Boolean,
      val deleted: Boolean,
      val kids: MutableList<Long> = mutableListOf(),
      var kidsComplete: Boolean = true,
  ) {
    /** The comment as the API would give it, to populate an item with. */
    fun toItem(): Item =
        GSON.fromJson(
            JsonObject().apply {
              addProperty("id", id)
              addProperty("type", "comment")
              addProperty("parent", parent)
              by?.let { addProperty("by", it) }
              addProperty("time", time)
              text?.let { addProperty("text", it) }
              addProperty("dead", dead)
              addProperty("deleted", deleted)
              add("kids", JsonArray().apply { kids.forEach { add(it) } })
            },
            HackerNewsItem::class.java,
        )
  }

  /** What one page gave: how many comment rows it had, and the next page's link, if any. */
  @VisibleForTesting data class Page(val rows: Int, val parsed: Int, val next: String?)

  private val mainHandler = Handler(Looper.getMainLooper())

  // Read once, on EXECUTOR: the first call loads the WebView provider, too slow for the main thread
  private val userAgent by lazy {
    runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
  }

  /**
   * Fetches story [storyId]'s comments, calling [callback] on the main thread with them by id, or
   * null to fall back to the API. Stops paging once [expected] comments have arrived or
   * [budgetMillis] has passed; whatever is missing then loads from the API as it's shown.
   */
  fun fetch(
      storyId: String,
      expected: Int,
      budgetMillis: Long,
      callback: (Map<Long, Comment>?) -> Unit,
  ) {
    EXECUTOR.execute {
      val result = runCatching { load(storyId, expected, budgetMillis, userAgent) }.getOrNull()
      mainHandler.post { callback(result) }
    }
  }

  @VisibleForTesting
  @WorkerThread
  internal fun load(
      storyId: String,
      expected: Int,
      budgetMillis: Long,
      userAgent: String?,
  ): Map<Long, Comment>? {
    val deadline = System.currentTimeMillis() + budgetMillis
    val comments = LinkedHashMap<Long, Comment>()
    val parents = mutableListOf<Long>()
    var url: String? = "$BASE_URL/item?id=$storyId"
    var page = 0
    while (url != null && page < MAX_PAGES) {
      if (page > 0) {
        // HN 503s pages asked for in quick succession; stop if the wait would overrun the budget
        if (System.currentTimeMillis() + PAGE_GAP_MILLIS > deadline) break
        Thread.sleep(PAGE_GAP_MILLIS)
      }
      val html = get(url, userAgent)
      if (html == null) {
        if (page == 0) return null else break
      }
      val before = comments.size
      val result = parse(html, storyId.toLong(), comments, parents)
      if (result.rows > 0 && result.parsed == 0 && comments.size == before) {
        if (page == 0) return null else break // rows it can't read: the markup changed
      }
      if (page == 0 && result.rows == 0 && expected > 0) {
        return null // comments expected but none on the page: not a page this understands
      }
      page++
      url = result.next
      // a page that added nothing new is a repeat, so later ones would be too
      if (comments.size == before || comments.size >= expected) break
    }
    if (url != null && comments.size < expected) {
      // Stopped short. Pages run in thread order, so only the comments still open at the end of
      // the last one, the latest at each indent, can have replies on the pages not fetched.
      parents.forEach { comments[it]?.kidsComplete = false }
    }
    return comments
  }

  @WorkerThread
  private fun get(url: String, userAgent: String?): String? {
    val request =
        Request.Builder()
            .url(url)
            .apply { userAgent?.let { header("User-Agent", it) } }
            .header("Cache-Control", "no-cache")
            .build()
    val call = callFactory.newCall(request)
    call.timeout().timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    call.execute().use { response ->
      // 503, 429 and 403 are HN turning requests away; any other failure is no better
      return if (response.isSuccessful) response.body.string() else null
    }
  }

  companion object {
    private const val BASE_URL = "https://news.ycombinator.com"
    private const val MAX_PAGES = 5
    private const val PAGE_GAP_MILLIS = 2000L
    private const val REQUEST_TIMEOUT_SECONDS = 6L
    private val GSON = Gson()
    // one thread: pages of one thread, and threads, are never fetched side by side
    private val EXECUTOR = Executors.newSingleThreadExecutor()

    /**
     * Reads the comment rows of an item page into [comments], linking each to its parent by indent.
     * [parents] holds the latest comment id at each indent and carries over between pages.
     */
    @VisibleForTesting
    fun parse(
        html: String,
        storyId: Long,
        comments: MutableMap<Long, Comment>,
        parents: MutableList<Long>,
    ): Page {
      val doc = Jsoup.parse(html, BASE_URL)
      val rows = doc.select("tr.athing.comtr")
      var parsed = 0
      for (row in rows) {
        val id = row.id().toLongOrNull() ?: continue
        val indent = row.selectFirst("td.ind")?.attr("indent")?.toIntOrNull() ?: continue
        while (parents.size > indent) parents.removeAt(parents.size - 1)
        val parent = if (indent == 0) storyId else parents.getOrNull(indent - 1) ?: continue
        parents.add(id)
        parsed++
        if (comments.containsKey(id)) continue // pages can overlap
        val by = row.selectFirst("span.comhead a[href^=user?id=]")?.text()
        // a removed comment keeps its row, its text replaced by a marker such as "[deleted]"
        val shown = row.selectFirst("div.comment")?.text()?.trim().orEmpty()
        val dead = shown.startsWith("[dead]") || shown.startsWith("[flagged]")
        val text = row.selectFirst("div.commtext")
        val deleted = shown.startsWith("[deleted]") || (by == null && text == null)
        comments[id] =
            Comment(
                id = id,
                parent = parent,
                by = by,
                time = parseTime(row.selectFirst("span.age")?.attr("title")),
                text = if (dead || deleted) null else text?.html(),
                dead = dead,
                deleted = deleted,
            )
        comments[parent]?.kids?.add(id)
      }
      return Page(
          rows.size,
          parsed,
          doc.selectFirst("a.morelink")?.absUrl("href")?.ifEmpty { null },
      )
    }

    /** "2026-11-30T13:54:05", in UTC, optionally followed by the epoch seconds. */
    @VisibleForTesting
    fun parseTime(title: String?): Long {
      if (title.isNullOrEmpty()) return 0L
      title.substringAfter(' ', "").toLongOrNull()?.let {
        return it
      }
      return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(title.substringBefore(' '))!!
                .time / 1000
          }
          .getOrDefault(0L)
    }
  }
}
