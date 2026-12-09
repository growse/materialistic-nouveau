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
package com.growse.android.io.github.hidroh.materialistic.item

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.core.os.BundleCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.AppBarLayout
import com.growse.android.io.github.hidroh.materialistic.R
import com.growse.android.io.github.hidroh.materialistic.accounts.UserServices
import com.growse.android.io.github.hidroh.materialistic.data.HackerNewsWebThread
import com.growse.android.io.github.hidroh.materialistic.data.Item
import com.growse.android.io.github.hidroh.materialistic.data.ItemManager
import com.growse.android.io.github.hidroh.materialistic.data.ItemManagerQualifiers
import com.growse.android.io.github.hidroh.materialistic.data.ResponseListener
import com.growse.android.io.github.hidroh.materialistic.data.SyncScheduler
import com.growse.android.io.github.hidroh.materialistic.data.WebItem
import com.growse.android.io.github.hidroh.materialistic.settings.PopupSettingsFragment
import com.growse.android.io.github.hidroh.materialistic.settings.Preferences
import com.growse.android.io.github.hidroh.materialistic.ui.AlertDialogBuilder
import com.growse.android.io.github.hidroh.materialistic.ui.KeyDelegate.RecyclerViewHelper
import com.growse.android.io.github.hidroh.materialistic.ui.LazyLoadFragment
import com.growse.android.io.github.hidroh.materialistic.ui.Navigable
import com.growse.android.io.github.hidroh.materialistic.ui.ResourcesProvider
import com.growse.android.io.github.hidroh.materialistic.ui.Scrollable
import com.growse.android.io.github.hidroh.materialistic.util.AppUtils
import com.growse.android.io.github.hidroh.materialistic.widget.PopupMenu
import com.growse.android.io.github.hidroh.materialistic.widget.SnappyLinearLayoutManager
import dagger.hilt.android.AndroidEntryPoint
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Named

@AndroidEntryPoint
class ItemFragment : LazyLoadFragment(), Scrollable, Navigable {
  @Inject @Named(ItemManagerQualifiers.HN) lateinit var itemManager: ItemManager
  @Inject lateinit var userServices: UserServices
  @Inject lateinit var popupMenu: PopupMenu
  @Inject lateinit var alertDialogBuilder: AlertDialogBuilder<*>
  @Inject lateinit var resourcesProvider: ResourcesProvider
  @Inject lateinit var syncScheduler: SyncScheduler
  @Inject lateinit var webThread: HackerNewsWebThread

  // views are kept across configuration changes when the instance is retained
  private lateinit var fragmentView: View
  private lateinit var recyclerView: RecyclerView
  private lateinit var emptyView: View
  private lateinit var swipeRefreshLayout: SwipeRefreshLayout
  private lateinit var itemDecoration: CommentItemDecoration
  private lateinit var scrollableHelper: RecyclerViewHelper

  private var item: Item? = null
  private var itemId: String = ""
  /** Set for the duration of a user-initiated refresh, so a saved story can be re-synced. */
  private var refreshing = false
  private var adapterItems: SinglePageItemRecyclerViewAdapter.SavedState? = null
  private var prefetchGeneration = 0
  /** Null until the item's comments have been bound, or when it has none. */
  private var adapter: ItemRecyclerViewAdapter<*>? = null
  @ItemManager.CacheMode private var cacheMode = ItemManager.MODE_DEFAULT
  private val preferenceObservable = Preferences.Observable()

  override fun onAttach(context: Context) {
    super.onAttach(context)
    preferenceObservable.subscribe(
        context,
        { key, contextChanged -> onPreferenceChanged(key, contextChanged) },
        R.string.pref_comment_display,
        R.string.pref_max_lines,
        R.string.pref_username,
        R.string.pref_line_height,
        R.string.pref_color_code,
        R.string.pref_thread_indicator,
        R.string.pref_tap_collapse,
        R.string.pref_font,
        R.string.pref_text_size,
        R.string.pref_smooth_scroll,
        R.string.pref_color_code_opacity,
    )
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (savedInstanceState != null) {
      cacheMode = savedInstanceState.getInt(STATE_CACHE_MODE, ItemManager.MODE_DEFAULT)
      item = BundleCompat.getParcelable(savedInstanceState, STATE_ITEM, Item::class.java)
      itemId = savedInstanceState.getString(STATE_ITEM_ID)!!
      adapterItems =
          BundleCompat.getParcelable(
              savedInstanceState,
              STATE_ADAPTER_ITEMS,
              SinglePageItemRecyclerViewAdapter.SavedState::class.java,
          )
    } else {
      val args = requireArguments()
      cacheMode = args.getInt(EXTRA_CACHE_MODE, ItemManager.MODE_DEFAULT)
      val webItem = BundleCompat.getParcelable(args, EXTRA_ITEM, WebItem::class.java)
      item = webItem as? Item
      itemId = webItem!!.id
    }
  }

  override fun onCreateView(
      inflater: LayoutInflater,
      container: ViewGroup?,
      savedInstanceState: Bundle?,
  ): View {
    if (isNewInstance) {
      fragmentView = inflater.inflate(R.layout.fragment_item, container, false)
      emptyView = fragmentView.findViewById(R.id.empty)
      recyclerView = fragmentView.findViewById(R.id.recycler_view)
      recyclerView.layoutManager = SnappyLinearLayoutManager(requireActivity(), PRELOAD_SCREENS)
      // the default animator cross-faded loading rows into loaded ones and, on a collapse,
      // faded rows out before moving the next thread up, leaving a gap
      recyclerView.itemAnimator = ThreadSlideAnimator()
      recyclerView.preserveFocusAfterLayout = false
      itemDecoration = CommentItemDecoration(requireActivity())
      recyclerView.addItemDecoration(itemDecoration)
      swipeRefreshLayout = fragmentView.findViewById(R.id.swipe_layout)
      swipeRefreshLayout.setColorSchemeResources(R.color.white)
      swipeRefreshLayout.setProgressBackgroundColorSchemeResource(R.color.redA200)
      swipeRefreshLayout.setOnRefreshListener {
        if (itemId.isEmpty()) {
          return@setOnRefreshListener
        }
        cacheMode = ItemManager.MODE_NETWORK
        refreshing = true
        adapter?.cacheMode = cacheMode
        loadKidData()
      }
    }
    return fragmentView
  }

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    if (isNewInstance) {
      scrollableHelper = RecyclerViewHelper(recyclerView, RecyclerViewHelper.SCROLL_ITEM)
      scrollableHelper.smoothScrollEnabled(Preferences.smoothScrollEnabled(requireActivity()))
    }
  }

  override fun createOptionsMenu(menu: Menu, inflater: MenuInflater) {
    inflater.inflate(R.menu.menu_item_view, menu)
  }

  override fun optionsItemSelected(item: MenuItem): Boolean {
    if (item.itemId == R.id.menu_comments) {
      showPreferences()
      return true
    }
    return super.optionsItemSelected(item)
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putParcelable(STATE_ITEM, item)
    outState.putString(STATE_ITEM_ID, itemId)
    outState.putParcelable(STATE_ADAPTER_ITEMS, adapterItems)
    outState.putInt(STATE_CACHE_MODE, cacheMode)
  }

  override fun onDestroy() {
    super.onDestroy()
    adapter?.detach(requireActivity(), recyclerView)
  }

  override fun onDetach() {
    super.onDetach()
    preferenceObservable.unsubscribe(requireActivity())
  }

  override fun scrollToTop() {
    scrollableHelper.scrollToTop()
  }

  override fun scrollToNext(): Boolean = scrollableHelper.scrollToNext()

  override fun scrollToPrevious(): Boolean = scrollableHelper.scrollToPrevious()

  override fun onNavigate(direction: Int) {
    val adapter = adapter ?: return // no kids
    adapter.getNextPosition(scrollableHelper.currentPosition, direction) { position ->
      // no binding lock: it drew the rows scrolled past empty, so the scroll was measured
      // against short rows and landed a screen off once they filled in
      scrollableHelper.scrollToPosition(position)
      scrollableHelper.flashWhenSettled(position)
    }
  }

  override fun load() {
    val item = item
    if (item != null) {
      if (adapterItems != null) bindKidData() else showWhenLoaded(item)
    } else if (itemId.isNotEmpty()) {
      loadKidData()
    }
  }

  private fun loadKidData() {
    itemManager.getItem(itemId, cacheMode, ItemResponseListener(this))
  }

  private fun onItemLoaded(item: Item?) {
    val refreshed = refreshing
    refreshing = false
    if (item == null) {
      swipeRefreshLayout.isRefreshing = false
      return
    }
    adapterItems = null
    this.item = item
    (activity as? ItemChangedListener)?.onItemChanged(item)
    showWhenLoaded(item)
    if (refreshed && item.isFavorite && isAdded) {
      // the story came back from the network, so we are online and its kid list is
      // current - bring the offline copy of the thread up to date with it
      syncScheduler.scheduleRefresh(requireActivity(), item.id)
    }
  }

  /**
   * Fetches the whole thread, then shows it in one go rather than a row at a time, keeping the
   * comment being read in place on a refresh. The current list stays up meanwhile. With no list up
   * yet, a fetch that takes longer than [FIRST_SHOW_TIMEOUT_MILLIS] doesn't leave it blank: the
   * thread shows as it stands, rows filling in as they bind, until the fetch lands.
   */
  private fun showWhenLoaded(item: Item) {
    val generation = ++prefetchGeneration
    swipeRefreshLayout.isRefreshing = true
    if (recyclerView.adapter == null) {
      recyclerView.postDelayed(
          {
            if (generation == prefetchGeneration && view != null && recyclerView.adapter == null) {
              bindKidData()
            }
          },
          FIRST_SHOW_TIMEOUT_MILLIS,
      )
    }
    prefetchKids(item) {
      if (generation != prefetchGeneration || view == null) {
        return@prefetchKids // superseded, or the view is gone
      }
      swipeRefreshLayout.isRefreshing = false
      val anchor = readingAnchor()
      // a tapped comment's selectable text keeps focus; restoring it into the new list asks for
      // it to be shown in full, which collapses the header. Keep the header as it was.
      recyclerView.findFocus()?.clearFocus()
      val appBar = activity?.findViewById<AppBarLayout>(R.id.appbar)
      val headerShown = appBar != null && appBar.top == 0
      adapterItems = null // any shown meanwhile were laid out before the thread was in
      bindKidData()
      anchor?.let { restoreAnchor(it) }
      if (headerShown) {
        appBar.setExpanded(true, false)
      }
    }
  }

  /**
   * Loads [item]'s whole thread into the item objects the adapter will show, then calls [onDone]:
   * from its HN page, in one request, where that works, else one API request per comment.
   */
  private fun prefetchKids(item: Item, onDone: () -> Unit) {
    // offline, or reading from the cache, the API's cache has the thread; the page doesn't
    if (cacheMode == ItemManager.MODE_CACHE || !AppUtils.hasConnection(requireContext())) {
      prefetchFromApi(item, onDone)
      return
    }
    webThread.fetch(item.id, item.descendants, PAGE_BUDGET_MILLIS) { comments ->
      when {
        view == null -> {}
        comments == null -> prefetchFromApi(item, onDone)
        else -> {
          populateFromPage(item.kidItems, comments)
          onDone()
        }
      }
    }
  }

  /**
   * Fills in the items [comments] has, and their replies. Any it hasn't, such as those past the
   * pages fetched, load from the API as their rows bind, and so does any whose replies may carry on
   * past them: populated, its reply list would be taken as whole and the rest never fetched. The
   * page leaves out dead comments its reader can't see, so a dead reply under a comment filled in
   * from it doesn't show; one on the story itself still loads from the API.
   */
  private fun populateFromPage(
      kids: Array<out Item>,
      comments: Map<Long, HackerNewsWebThread.Comment>,
  ) {
    for (kid in kids) {
      val comment = comments[kid.longId]?.takeIf { it.kidsComplete } ?: continue
      kid.populate(comment.toItem())
      populateFromPage(kid.kidItems, comments)
    }
  }

  /**
   * Loads [item]'s replies, theirs and so on, from the API into the item objects the adapter will
   * show, then calls [onDone]. Whatever isn't back within [PREFETCH_TIMEOUT_MILLIS] loads as its
   * row binds.
   */
  private fun prefetchFromApi(item: Item, onDone: () -> Unit) {
    var pending = 0
    var done = false
    val finish = {
      if (!done) {
        done = true
        onDone()
      }
    }
    fun fetch(kid: Item) {
      pending++
      itemManager.getItem(
          kid.id,
          cacheMode,
          object : ResponseListener<Item?> {
            override fun onResponse(response: Item?) {
              if (response != null && !done) {
                kid.populate(response)
                kid.kidItems.forEach { fetch(it) }
              }
              if (--pending == 0) finish()
            }

            override fun onError(errorMessage: String?) {
              if (--pending == 0) finish()
            }
          },
      )
    }
    item.kidItems.forEach { fetch(it) }
    if (pending == 0) {
      finish()
    } else {
      recyclerView.postDelayed(finish, PREFETCH_TIMEOUT_MILLIS)
    }
  }

  /** The first visible comment and its offset, unless the list is at its top. */
  private fun readingAnchor(): Pair<Long, Int>? {
    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return null
    val position = layoutManager.findFirstVisibleItemPosition()
    if (position <= 0) {
      return null
    }
    val id = recyclerView.adapter?.getItemId(position) ?: return null
    return id to (layoutManager.findViewByPosition(position)?.top ?: 0)
  }

  private fun restoreAnchor(anchor: Pair<Long, Int>) {
    val adapter = recyclerView.adapter ?: return
    val position = (0..<adapter.itemCount).firstOrNull { adapter.getItemId(it) == anchor.first }
    if (position != null) {
      (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
          position,
          anchor.second,
      )
    }
  }

  private fun bindKidData() {
    val item = item
    if (item == null || item.kidCount == 0) {
      emptyView.isVisible = true
      return
    }
    emptyView.isVisible = false
    val displayOption = Preferences.getCommentDisplayOption(requireActivity())
    val adapter =
        if (Preferences.isSinglePage(requireActivity(), displayOption)) {
          val autoExpand = Preferences.isAutoExpand(requireActivity(), displayOption)
          // if collapsed or no saved state then start a fresh (adapter items all collapsed)
          val adapterItems =
              adapterItems?.takeIf { autoExpand }
                  ?: SinglePageItemRecyclerViewAdapter.SavedState(ArrayList(item.kidItems.asList()))
                      .also { if (autoExpand) it.expandAll() }
          this.adapterItems = adapterItems
          SinglePageItemRecyclerViewAdapter(
              itemManager,
              userServices,
              popupMenu,
              alertDialogBuilder,
              resourcesProvider,
              adapterItems,
              autoExpand,
          )
        } else {
          MultiPageItemRecyclerViewAdapter(
              itemManager,
              userServices,
              popupMenu,
              alertDialogBuilder,
              item.kidItems,
          )
        }
    // a refresh builds a new adapter: the old one's swipe handler would otherwise stay on the
    // list and take drags first, toggling rows of the list it no longer shows
    this.adapter?.detach(requireActivity(), recyclerView)
    this.adapter = adapter
    adapter.cacheMode = cacheMode
    adapter.initDisplayOptions(requireActivity())
    adapter.attach(requireActivity(), recyclerView)
    recyclerView.adapter = adapter
  }

  @SuppressLint("NotifyDataSetChanged")
  private fun onPreferenceChanged(key: Int, contextChanged: Boolean) {
    if (contextChanged || key == R.string.pref_comment_display) {
      load()
      return
    }
    val adapter = adapter ?: return
    val context = requireActivity()
    scrollableHelper.smoothScrollEnabled(Preferences.smoothScrollEnabled(context))
    itemDecoration.setColorCodeEnabled(Preferences.colorCodeEnabled(context))
    itemDecoration.setThreadIndicatorEnabled(Preferences.threadIndicatorEnabled(context))
    adapter.initDisplayOptions(context)
    adapter.notifyDataSetChanged()
  }

  private fun showPreferences() {
    PopupSettingsFragment()
        .apply {
          arguments =
              bundleOf(
                  PopupSettingsFragment.EXTRA_TITLE to R.string.font_options,
                  PopupSettingsFragment.EXTRA_SUMMARY to R.string.pull_up_hint,
                  PopupSettingsFragment.EXTRA_XML_PREFERENCES to
                      intArrayOf(R.xml.preferences_font, R.xml.preferences_comments),
              )
        }
        .show(parentFragmentManager, PopupSettingsFragment::class.java.name)
  }

  private class ItemResponseListener(itemFragment: ItemFragment) : ResponseListener<Item?> {
    private val fragment = WeakReference(itemFragment)

    override fun onResponse(response: Item?) {
      fragment.get()?.takeIf { it.isAttached }?.onItemLoaded(response)
    }

    override fun onError(errorMessage: String?) {
      fragment.get()?.takeIf { it.isAttached }?.onItemLoaded(null)
    }
  }

  internal interface ItemChangedListener {
    fun onItemChanged(item: Item)
  }

  companion object {
    @JvmField val EXTRA_ITEM: String = ItemFragment::class.java.name + ".EXTRA_ITEM"
    @JvmField val EXTRA_CACHE_MODE: String = ItemFragment::class.java.name + ".EXTRA_CACHE_MODE"
    private const val STATE_ITEM = "state:item"
    private const val STATE_ITEM_ID = "state:itemId"
    private const val STATE_ADAPTER_ITEMS = "state:adapterItems"
    private const val STATE_CACHE_MODE = "state:cacheMode"
    // comments are fetched one at a time as their rows bind, so bind well ahead of the reader
    private const val PRELOAD_SCREENS = 3
    // a huge thread shows what has arrived by then; the rest loads as its rows bind
    private const val PREFETCH_TIMEOUT_MILLIS = 5000L
    // the first page, plus any more that fit with HN's spacing between page requests
    private const val PAGE_BUDGET_MILLIS = 4000L
    // how long a story's comments may stay blank waiting for the thread before they show anyway
    private const val FIRST_SHOW_TIMEOUT_MILLIS = 2000L
  }
}
