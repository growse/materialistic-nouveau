package com.growse.android.io.github.hidroh.materialistic.data

import android.content.Context
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.mockito.kotlin.mock

class HackerNewsWebThreadTest :
    StringSpec(
        {
          fun row(id: Long, indent: Int, by: String?, text: String?, marker: String? = null) =
              """
              <tr class="athing comtr" id="$id"><td><table><tr>
                <td class="ind" indent="$indent"><img src="s.gif" width="${indent * 40}"></td>
                <td class="default">
                  <span class="comhead">${by?.let { "<a href=\"user?id=$it\">$it</a>" } ?: ""}
                    <span class="age" title="2026-01-02T03:04:05"><a href="item?id=$id">1 hour ago</a></span>
                  </span>
                  <div class="comment">${text?.let { "<div class=\"commtext c00\">$it</div>" } ?: marker ?: ""}
                    <div class="reply"><a href="reply?id=$id">reply</a></div></div>
                </td></tr></table></td></tr>
              """

          fun page(vararg rows: String, more: String? = null) =
              """<html><body><table class="comment-tree">${rows.joinToString("")}</table>
                 ${more?.let { "<a href=\"$it\" class=\"morelink\">More</a>" } ?: ""}</body></html>"""

          "nests replies under their parents by indent, in the page's order" {
            val comments = LinkedHashMap<Long, HackerNewsWebThread.Comment>()
            val html =
                page(
                    row(11, 0, "ada", "First"),
                    row(12, 1, "brook", "Reply"),
                    row(13, 2, "cyd", "Deeper"),
                    row(14, 1, "dee", "Second reply"),
                    row(15, 0, "eli", "Next thread<p>two paragraphs"),
                )

            val page = HackerNewsWebThread.parse(html, 1, comments, mutableListOf())

            page.rows shouldBe 5
            page.next shouldBe null
            comments.keys.toList() shouldContainExactly listOf(11L, 12L, 13L, 14L, 15L)
            comments.getValue(11).kids shouldContainExactly listOf(12L, 14L)
            comments.getValue(12).kids shouldContainExactly listOf(13L)
            comments.getValue(13).parent shouldBe 12
            comments.getValue(15).parent shouldBe 1
            comments.getValue(11).by shouldBe "ada"
            comments.getValue(15).text shouldBe "Next thread\n<p>two paragraphs</p>"
            comments.getValue(11).time shouldBe 1767323045
          }

          "keeps removed comments' places, marked" {
            val comments = LinkedHashMap<Long, HackerNewsWebThread.Comment>()
            val html =
                page(
                    row(21, 0, null, null, marker = "[deleted]"),
                    row(22, 1, "fay", "Still here"),
                    row(23, 0, "gus", null, marker = "[flagged]"),
                )

            HackerNewsWebThread.parse(html, 1, comments, mutableListOf())

            comments.getValue(21).deleted shouldBe true
            comments.getValue(21).kids shouldContainExactly listOf(22L)
            comments.getValue(23).dead shouldBe true
            comments.getValue(23).deleted shouldBe false
          }

          "follows on from the last page, which may repeat a comment" {
            val comments = LinkedHashMap<Long, HackerNewsWebThread.Comment>()
            val parents = mutableListOf<Long>()
            val first =
                HackerNewsWebThread.parse(
                    page(
                        row(31, 0, "hal", "One"),
                        row(32, 1, "ivy", "Two"),
                        more = "item?id=1&p=2",
                    ),
                    1,
                    comments,
                    parents,
                )
            HackerNewsWebThread.parse(
                page(
                    row(32, 1, "ivy", "Two"),
                    row(33, 2, "jo", "Three"),
                    row(34, 0, "kai", "Four"),
                ),
                1,
                comments,
                parents,
            )

            first.next shouldBe "https://news.ycombinator.com/item?id=1&p=2"
            comments.keys.toList() shouldContainExactly listOf(31L, 32L, 33L, 34L)
            comments.getValue(32).kids shouldContainExactly listOf(33L)
          }

          /** A thread whose requests get [pages] in turn, without going to the network. */
          fun webThread(vararg pages: String): HackerNewsWebThread {
            val responses = pages.iterator()
            val client =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                      Response.Builder()
                          .request(chain.request())
                          .protocol(Protocol.HTTP_1_1)
                          .code(200)
                          .message("OK")
                          .body(responses.next().toResponseBody())
                          .build()
                    }
                    .build()
            return HackerNewsWebThread(client, mock<Context>())
          }

          "marks comments whose replies may carry on past the last page fetched" {
            val thread =
                webThread(
                    page(
                        row(41, 0, "lee", "Closed"),
                        row(42, 1, "max", "Closed reply"),
                        row(43, 0, "ned", "Open"),
                        row(44, 1, "oli", "Open reply"),
                        more = "item?id=1&p=2",
                    ),
                )

            // no budget for a second page, so the thread stops after the first
            val comments = thread.load("1", expected = 10, budgetMillis = 0, userAgent = null)!!

            comments.keys.toList() shouldContainExactly listOf(41L, 42L, 43L, 44L)
            comments.getValue(41).kidsComplete shouldBe true
            comments.getValue(42).kidsComplete shouldBe true
            comments.getValue(43).kidsComplete shouldBe false
            comments.getValue(44).kidsComplete shouldBe false
          }

          "marks every comment whole when the thread ends on the page" {
            val thread = webThread(page(row(51, 0, "pat", "Only"), row(52, 1, "quin", "Reply")))

            val comments = thread.load("1", expected = 10, budgetMillis = 0, userAgent = null)!!

            comments.values.map { it.kidsComplete } shouldContainExactly listOf(true, true)
          }

          "reads times with or without epoch seconds" {
            HackerNewsWebThread.parseTime("2026-01-02T03:04:05") shouldBe 1767323045
            HackerNewsWebThread.parseTime("2026-01-02T03:04:05 1767323045") shouldBe 1767323045
            HackerNewsWebThread.parseTime(null) shouldBe 0
          }

          "makes items the API would have given" {
            val comment =
                HackerNewsWebThread.Comment(
                    id = 41,
                    parent = 1,
                    by = "lou",
                    time = 1767323045,
                    text = "Hi",
                    dead = false,
                    deleted = false,
                    kids = mutableListOf(42, 43),
                )

            val item = comment.toItem()

            item.id shouldBe "41"
            item.parent shouldBe "1"
            item.by shouldBe "lou"
            item.text shouldBe "Hi"
            item.kids!!.toList() shouldContainExactly listOf(42L, 43L)
            item.type shouldBe "comment"
          }
        },
    )
