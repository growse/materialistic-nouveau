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
import android.content.res.TypedArray
import android.graphics.Canvas
import android.os.Parcel
import android.os.Parcelable
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.collection.LongSparseArray
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.growse.android.io.github.hidroh.materialistic.R
import com.growse.android.io.github.hidroh.materialistic.accounts.UserServices
import com.growse.android.io.github.hidroh.materialistic.data.Item
import com.growse.android.io.github.hidroh.materialistic.data.ItemManager
import com.growse.android.io.github.hidroh.materialistic.settings.Preferences
import com.growse.android.io.github.hidroh.materialistic.settings.Preferences.colorCodeEnabled
import com.growse.android.io.github.hidroh.materialistic.settings.Preferences.colorCodeOpacity
import com.growse.android.io.github.hidroh.materialistic.ui.AlertDialogBuilder
import com.growse.android.io.github.hidroh.materialistic.ui.Navigable
import com.growse.android.io.github.hidroh.materialistic.ui.ResourcesProvider
import com.growse.android.io.github.hidroh.materialistic.util.AppUtils
import com.growse.android.io.github.hidroh.materialistic.util.AppUtils.getDimensionInDp
import com.growse.android.io.github.hidroh.materialistic.widget.PopupMenu

class SinglePageItemRecyclerViewAdapter(
    itemManager: ItemManager,
    userServices: UserServices,
    popupMenu: PopupMenu,
    alertDialogBuilder: AlertDialogBuilder<*>?,
    private val resourcesProvider: ResourcesProvider,
    private val state: SavedState,
    private val autoExpand: Boolean,
) :
    ItemRecyclerViewAdapter<ToggleItemViewHolder>(
        itemManager,
        userServices,
        popupMenu,
        alertDialogBuilder,
    ) {
  private val TOGGLE = Any()
  private val scrollListener: RecyclerView.OnScrollListener =
      object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
          if (newState == RecyclerView.SCROLL_STATE_IDLE) {
            unlockBinding()
          }
        }
      }
  private var levelIndicatorWidth = 0
  private var colorCoded = true
  private var colors: TypedArray? = null
  private var itemTouchHelper: ItemTouchHelper? = null
  private var lock: IntArray? = null
  private var colorOpacity = 100
  private var tapToCollapse = false

  // A dragged row never swipes away: it springs back, and toggles if let go past the mark.
  // Swiped away, ItemTouchHelper held it aside until the item animator went idle, so it could
  // stay stuck there.
  private var toggleOnRelease: RecyclerView.ViewHolder? = null

  @SuppressLint("ClickableViewAccessibility") // watches for a cancel only; never consumes
  override fun attach(context: Context, recyclerView: RecyclerView) {
    super.attach(context, recyclerView)
    levelIndicatorWidth = getDimensionInDp(context, R.dimen.level_indicator_width)
    colors = resourcesProvider.obtainTypedArray(R.array.color_codes)
    itemTouchHelper =
        ItemTouchHelper(
            object :
                ItemTouchHelper.SimpleCallback(
                    0,
                    ItemTouchHelper.RIGHT,
                ) {
              override fun onMove(
                  recyclerView: RecyclerView,
                  viewHolder: RecyclerView.ViewHolder,
                  target: RecyclerView.ViewHolder,
              ): Boolean {
                return false
              }

              override fun getSwipeDirs(
                  recyclerView: RecyclerView,
                  viewHolder: RecyclerView.ViewHolder,
              ): Int {
                val item = getItem(viewHolder.absoluteAdapterPosition)
                if (item == null || item.kidCount == 0) {
                  return 0
                }
                return super.getSwipeDirs(recyclerView, viewHolder)
              }

              override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

              override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

              override fun onSelectedChanged(
                  viewHolder: RecyclerView.ViewHolder?,
                  actionState: Int,
              ) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState != ItemTouchHelper.ACTION_STATE_IDLE) {
                  return
                }
                val released = toggleOnRelease ?: return
                toggleOnRelease = null
                getItem(released.absoluteAdapterPosition)?.let { toggleKids(it) }
              }

              override fun onChildDraw(
                  c: Canvas,
                  recyclerView: RecyclerView,
                  viewHolder: RecyclerView.ViewHolder,
                  dX: Float,
                  dY: Float,
                  actionState: Int,
                  isCurrentlyActive: Boolean,
              ) {
                val swipeWidth = viewHolder.itemView.width * TOGGLE_DRAG_FRACTION
                if (isCurrentlyActive) {
                  toggleOnRelease = if (dX >= swipeWidth) viewHolder else null
                }
                super.onChildDraw(
                    c,
                    recyclerView,
                    viewHolder,
                    dX.coerceIn(-swipeWidth, swipeWidth),
                    dY,
                    actionState,
                    isCurrentlyActive,
                )
              }

              override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float =
                  Float.MAX_VALUE
            },
        )
    itemTouchHelper!!.attachToRecyclerView(recyclerView)
    // ItemTouchHelper ends a cancelled drag as it does a released one; a cancelled one, such as
    // when the pager takes the gesture over, wasn't let go, so it doesn't toggle. This runs before
    // the list passes the event on to ItemTouchHelper.
    recyclerView.setOnTouchListener { _, event ->
      if (event.actionMasked == MotionEvent.ACTION_CANCEL) toggleOnRelease = null
      false
    }
    recyclerView.addOnScrollListener(scrollListener)
  }

  override fun detach(context: Context, recyclerView: RecyclerView) {
    super.detach(context, recyclerView)
    recyclerView.removeOnScrollListener(scrollListener)
    colors!!.recycle()
    itemTouchHelper!!.attachToRecyclerView(null)
    recyclerView.setOnTouchListener(null)
    toggleOnRelease = null
  }

  override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ToggleItemViewHolder {
    if (viewType == VIEW_TYPE_FOOTER) {
      return ToggleItemViewHolder(
          layoutInflater.inflate(R.layout.item_footer, parent, false),
          null,
      )
    }
    val holder = ToggleItemViewHolder(layoutInflater.inflate(R.layout.item_comment, parent, false))
    val params = holder.itemView.layoutParams as RecyclerView.LayoutParams
    params.leftMargin = levelIndicatorWidth * viewType
    holder.itemView.layoutParams = params
    return holder
  }

  override fun onBindViewHolder(
      holder: ToggleItemViewHolder,
      position: Int,
      payloads: MutableList<Any?>,
  ) {
    if (payloads.contains(TOGGLE)) {
      val item = getItem(position)
      if (item != null) {
        bindToggle(holder, item, state.isExpanded(item))
      }
    } else {
      super.onBindViewHolder(holder, position, payloads)
    }
  }

  override fun onBindViewHolder(holder: ToggleItemViewHolder, position: Int) {
    if (holder.isFooter) {
      return
    }
    if (lock != null && lock!![0] <= position && position <= lock!![1]) {
      clear(holder)
      return
    }
    if (colorCoded && colors != null && colors!!.length() > 0) {
      holder.level!!.visibility = View.VISIBLE
      holder.level!!.setBackgroundColor(getThreadColor(getItemViewType(position)))
      holder.level!!.alpha = colorOpacity / 100f
    } else {
      holder.level!!.visibility = View.GONE
    }
    super.onBindViewHolder(holder, position)
  }

  override fun getItemViewType(position: Int): Int {
    val item = getItem(position)
    if (item == null) { // footer
      return VIEW_TYPE_FOOTER
    }
    return item.level - 1
  }

  override fun getItemCount(): Int {
    return state.size()
  }

  override fun initDisplayOptions(context: Context) {
    tapToCollapse = Preferences.tapToCollapseEnabled(context)
    colorCoded = colorCodeEnabled(context)
    colorOpacity = colorCodeOpacity(context)
    super.initDisplayOptions(context)
  }

  override fun getNextPosition(
      position: Int,
      direction: Int,
      callback: PositionCallback,
  ) {
    if (position < 0) {
      return
    }
    val item = getItem(position) ?: return
    val id = item.getNeighbour(direction)
    when (direction) {
      Navigable.DIRECTION_UP ->
          // no more previous sibling (or it isn't listed), try previous list item
          setSelectedPosition(
              state.indexOf(id).takeIf { id != 0L && it >= 0 } ?: (position - 1),
              callback,
          )

      Navigable.DIRECTION_DOWN ->
          // no more next sibling (or it isn't listed), try next list item
          setSelectedPosition(
              state.indexOf(id).takeIf { id != 0L && it >= 0 } ?: (position + 1),
              callback,
          )

      Navigable.DIRECTION_LEFT ->
          if (id != 0L) {
            setSelectedPosition(state.indexOf(id), callback)
          }

      Navigable.DIRECTION_RIGHT ->
          if (id == 0L) { // no kids, try next list item
            setSelectedPosition(position + 1, callback)
          } else if (state.isExpanded(item)) {
            setSelectedPosition(state.indexOf(id), callback)
          } else {
            expand(item, callback)
          }

      Navigable.DIRECTION_THREAD_TOP -> setSelectedPosition(getThreadTopPosition(item), callback)
    }
  }

  override fun getThreadTopPosition(item: Item): Int {
    var top = item
    while (top.level > 1) {
      // stop at a parent that isn't listed
      val index = state.indexOf(top.getNeighbour(Navigable.DIRECTION_LEFT))
      top = (if (index >= 0) state.get(index) else null) ?: break
    }
    return state.indexOf(top)
  }

  override fun getItem(position: Int): Item? {
    if (position < 0 || position >= state.size()) {
      return null
    }
    return state.get(position)
  }

  override fun onItemLoaded(position: Int, item: Item) {
    // item position may already be shifted due to expansion, need to get new position
    val index = state.indexOf(item)
    if (index in 0..<itemCount) {
      notifyItemChanged(index)
    }
  }

  override fun clear(holder: ToggleItemViewHolder) {
    super.clear(holder)
    holder.hiddenCount!!.visibility = View.GONE
    holder.toggleButton!!.visibility = View.GONE
    holder.itemView.setOnClickListener(null)
    holder.itemView.isClickable = false
    holder.postedTextView.setOnTouchListener(null)
    holder.contentTextView.setOnTouchListener(null)
  }

  override fun bind(holder: ToggleItemViewHolder, item: Item) {
    super.bind(holder, item)
    holder.postedTextView.text = item.getDisplayedTime(context!!)
    holder.postedTextView.append(
        item.getDisplayedAuthor(
            context!!,
            true,
            getThreadColor(getItemViewType(holder.absoluteAdapterPosition)),
        ),
    )
    bindKids(holder, item)
  }

  override fun lockBinding(lock: IntArray?) {
    this.lock = lock
  }

  fun unlockBinding() {
    if (lock != null) {
      notifyItemRangeChanged(lock!![0], lock!![1] - lock!![0] + 1)
      lock = null
    }
  }

  private fun getThreadColor(itemViewType: Int): Int {
    return if (colorCoded) colors!!.getColor(itemViewType % colors!!.length(), 0) else 0
  }

  private fun bindKids(holder: ToggleItemViewHolder, item: Item) {
    holder.hiddenCount!!.visibility = View.GONE
    if (item.kidCount == 0) {
      return
    }
    if (!item.isCollapsed && autoExpand) {
      expand(item)
    }
    bindToggle(holder, item, state.isExpanded(item))
  }

  fun toggleKids(item: Item) {
    (recyclerView?.itemAnimator as? ThreadSlideAnimator)?.arm()
    val expanded = state.isExpanded(item)
    item.isCollapsed = !item.isCollapsed
    if (expanded) {
      collapse(item)
    } else {
      expand(item)
    }
  }

  private fun bindToggle(holder: ToggleItemViewHolder, item: Item, expanded: Boolean) {
    if (!tapToCollapse) {
      // a toggle row under the comment, as before tapping the comment could
      holder.hiddenCount!!.visibility = View.GONE
      holder.toggle!!.text =
          context!!
              .resources
              .getQuantityString(R.plurals.comments_count, item.kidCount, item.kidCount)
      holder.toggle!!.setCompoundDrawablesWithIntrinsicBounds(
          0,
          0,
          if (expanded) R.drawable.ic_expand_less_white_24dp
          else R.drawable.ic_expand_more_white_24dp,
          0,
      )
      holder.toggleButton!!.visibility = View.VISIBLE
      holder.toggleButton!!.setOnClickListener { toggleKids(item) }
      return
    }
    holder.hiddenCount!!.apply {
      // a reply about to expand by itself would otherwise flash its pill for a frame
      isVisible = !expanded && !(autoExpand && !item.isCollapsed)
      val count = countReplies(item)
      text = context.getString(R.string.hidden_count, count)
      contentDescription =
          resources.getQuantityString(R.plurals.hidden_count_description, count, count)
    }
    // tapping anywhere on the comment, bar its links, toggles its replies
    val toggle = { toggleKids(item) }
    holder.itemView.setOnClickListener { toggle() }
    holder.contentView.setOnClickListener { toggle() }
    toggleOnTap(holder.postedTextView, toggle)
    toggleOnTap(holder.contentTextView, toggle, AppUtils.linkTouchListener())
  }

  /** Every reply under [item], as far as they have loaded. */
  private fun countReplies(item: Item): Int =
      // kidCount first: reading kidItems of a reply that hasn't loaded caches it as having none
      item.kidItems.sumOf { 1 + if (it.kidCount > 0) countReplies(it) else 0 }

  /**
   * Runs [onTap] on a single tap of [view] that isn't on a link or ending a selection. A click
   * listener won't do: selectable text takes focus on the first tap instead of clicking. The
   * detector only watches, so selection, long press and links behave as before.
   *
   * A view has one touch listener, so one that opens links, as the comment text's does, is passed
   * as [links] to keep it: it sees each touch first, and those it takes never toggle.
   */
  // accessibility clicks go through the row's own click listener; this only watches touches
  @SuppressLint("ClickableViewAccessibility")
  private fun toggleOnTap(
      view: TextView,
      onTap: () -> Unit,
      links: View.OnTouchListener? = null,
  ) {
    val detector =
        GestureDetector(
            view.context,
            object : GestureDetector.SimpleOnGestureListener() {
              override fun onDown(e: MotionEvent): Boolean = true

              override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!view.hasSelection() && !isLinkAt(view, e.x, e.y)) {
                  onTap()
                }
                return true
              }
            },
        )
    view.setOnTouchListener { v, event ->
      if (links?.onTouch(v, event) == true) {
        return@setOnTouchListener true
      }
      detector.onTouchEvent(event)
      false
    }
  }

  private fun isLinkAt(view: TextView, x: Float, y: Float): Boolean {
    val layout = view.layout ?: return false
    val text = view.text as? Spanned ?: return false
    val line = layout.getLineForVertical((y - view.totalPaddingTop + view.scrollY).toInt())
    val offset = layout.getOffsetForHorizontal(line, x - view.totalPaddingLeft + view.scrollX)
    return text.getSpans(offset, offset, ClickableSpan::class.java).isNotEmpty()
  }

  private fun expand(item: Item, callback: PositionCallback? = null) {
    if (state.isExpanded(item)) {
      return
    }
    recyclerView!!.post {
      if (recyclerView == null) {
        return@post // adapter detached
      }
      // state may have changed since this was posted: a rebind may have queued a duplicate
      // expansion, or an ancestor may have been collapsed and removed this item
      if (state.isExpanded(item) || state.indexOf(item) < 0) {
        return@post
      }
      // the whole thread at once, so it slides into view as one block
      val (index, count) = state.expandThread(item)
      notifyItemRangeInserted(index, count)
      notifyItemChanged(index - 1, TOGGLE)
      val animator = recyclerView!!.itemAnimator
      if (animator == null) {
        recyclerView!!.post { setSelectedPosition(index, callback) }
      } else {
        animator.isRunning { setSelectedPosition(index, callback) }
      }
    }
  }

  private fun collapse(item: Item) {
    val collapsedState = state.collapse(item)
    notifyItemRangeRemoved(collapsedState[0], collapsedState[1])
    notifyItemChanged(collapsedState[0] - 1, TOGGLE)
  }

  private fun setSelectedPosition(position: Int, callback: PositionCallback?) {
    callback?.onPosition(position)
  }

  class SavedState : Parcelable {
    private val list = ArrayList<Item?>()
    private val map = LongSparseArray<Item>()
    private val expanded = HashSet<String>()

    constructor(list: ArrayList<Item?>) {
      list.add(null) // footer
      addAll(0, list)
    }

    internal constructor(source: Parcel) {
      val savedList = ArrayList<Item?>()
      @Suppress("DEPRECATION") source.readList(savedList, Item::class.java.classLoader)
      addAll(0, savedList)
      expanded.addAll(source.createStringArrayList()!!)
    }

    override fun describeContents(): Int {
      return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
      dest.writeList(list)
      dest.writeStringList(ArrayList(expanded))
    }

    fun size(): Int {
      return list.size
    }

    fun get(position: Int): Item? {
      return list.get(position)
    }

    fun indexOf(itemId: Long): Int {
      // a missing id would match the footer's null and send navigation to the end of the thread
      val item = map.get(itemId) ?: return -1
      return indexOf(item)
    }

    fun indexOf(item: Item?): Int {
      return list.indexOf(item)
    }

    fun isExpanded(item: Item): Boolean {
      return isExpanded(item.id)
    }

    fun isExpanded(itemId: String): Boolean {
      return expanded.contains(itemId)
    }

    /**
     * Expands every loaded reply the reader hasn't collapsed, so a fetched thread shows whole
     * rather than opening a level per frame as its rows bind.
     */
    /**
     * Expands [item] and every loaded reply under it the reader hasn't collapsed.
     *
     * @return the index the replies start at, and how many were inserted
     */
    fun expandThread(item: Item): Pair<Int, Int> {
      val before = list.size
      val start = expand(item)
      var i = start
      while (i < start + (list.size - before)) { // the range grows as replies open
        val reply = list[i]
        if (reply != null && reply.kidCount > 0 && !reply.isCollapsed && !isExpanded(reply)) {
          expand(reply)
        }
        i++
      }
      return start to list.size - before
    }

    fun expandAll() {
      var i = 0
      while (i < list.size) { // grows as replies are inserted after their parent
        val item = list[i]
        if (item != null && item.kidCount > 0 && !item.isCollapsed && !isExpanded(item)) {
          expand(item)
        }
        i++
      }
    }

    fun expand(item: Item): Int {
      expanded.add(item.id)
      val index = indexOf(item) + 1
      addAll(index, item.kidItems.asList()) // recursive
      return index
    }

    fun collapse(item: Item): IntArray {
      val index = indexOf(item) + 1
      val count = recursiveRemove(item)
      return intArrayOf(index, count)
    }

    private fun addAll(index: Int, items: List<Item?>) {
      list.addAll(index, items)
      for (item in items) {
        if (item != null) {
          map.put(item.longId, item)
        }
      }
    }

    private fun recursiveRemove(item: Item): Int {
      if (!isExpanded(item.id)) {
        return 0
      }
      // if item is already expanded, its kids must be added, so we need to remove them
      var count = item.kidCount
      expanded.remove(item.id)
      for (kid in item.kidItems) {
        count += recursiveRemove(kid)
        remove(kid)
      }
      return count
    }

    private fun remove(item: Item) {
      list.remove(item)
      map.remove(item.longId)
    }

    companion object {
      @JvmField
      val CREATOR: Parcelable.Creator<SavedState?> =
          object : Parcelable.Creator<SavedState?> {
            override fun createFromParcel(source: Parcel): SavedState {
              return SavedState(source)
            }

            override fun newArray(size: Int): Array<SavedState?> {
              return arrayOfNulls(size)
            }
          }
    }
  }

  companion object {
    // how far a row is dragged to toggle its replies, as a share of its width
    private const val TOGGLE_DRAG_FRACTION = 0.1f
    private const val VIEW_TYPE_FOOTER = -1
  }
}
