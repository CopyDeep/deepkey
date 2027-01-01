package com.copydeep.deepkey

import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.phrase.CustomPhraseIndex
import com.copydeep.deepkey.ime.phrase.CustomPhraseStore
import com.copydeep.deepkey.ui.chrome.AppLocaleActivity
import com.copydeep.deepkey.ui.chrome.IosScreenChrome
import com.copydeep.deepkey.ui.phrase.CustomPhraseEditorDialog

/**
 * Secondary screen for managing user-defined custom phrases (text replacement).
 * Changes persist locally and sync live to [com.copydeep.deepkey.ime.DeepKeyService].
 */
class CustomPhrasesActivity : AppLocaleActivity() {

    private class PhraseRowHolder(
        val root: LinearLayout,
        val phraseView: TextView,
        val triggerView: TextView,
    ) {
        var boundEntry: CustomPhrase? = null
        var boundRippleRes: Int = 0
    }

    private lateinit var store: CustomPhraseStore
    private lateinit var emptyView: View
    private lateinit var listContainer: LinearLayout
    private lateinit var addAction: TextView
    private var cardGroup: LinearLayout? = null
    private val rowHolders = ArrayList<PhraseRowHolder>()
    private var renderedIndex: CustomPhraseIndex? = null

    private val phraseListener = CustomPhraseStore.Listener { index ->
        if (isDestroyed || isFinishing) return@Listener
        setAddActionReady(true)
        render(index)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_custom_phrases)

        store = CustomPhraseStore.shared(applicationContext)
        addAction = findViewById(R.id.subpage_action)
        addAction.text = "+"
        addAction.contentDescription = getString(R.string.custom_phrases_add_a11y)
        addAction.visibility = View.VISIBLE
        setAddActionReady(store.isHydrated)
        addAction.setOnClickListener { openEditor(existing = null) }

        IosScreenChrome.bindSubpageTopBar(this, R.string.custom_phrases_title)
        IosScreenChrome.applySubpageWindowInsets(
            root = findViewById(R.id.subpage_root),
            content = findViewById(R.id.custom_phrases_content),
        )

        emptyView = findViewById(R.id.custom_phrases_empty_view)
        listContainer = findViewById(R.id.custom_phrases_list_container)
    }

    override fun onStart() {
        super.onStart()
        store.addListener(phraseListener)
    }

    override fun onStop() {
        store.removeListener(phraseListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (isRecreatingForLocale) return
        if (store.isHydrated) {
            setAddActionReady(true)
            render(store.currentIndex)
        } else {
            setAddActionReady(false)
            store.ensureHydratedAsync { index ->
                if (isDestroyed || isFinishing) return@ensureHydratedAsync
                setAddActionReady(true)
                render(index)
            }
        }
    }

    private fun setAddActionReady(ready: Boolean) {
        addAction.isEnabled = ready
        addAction.alpha = if (ready) 1f else 0.35f
    }

    private fun render(index: CustomPhraseIndex) {
        if (renderedIndex == index) return
        renderedIndex = index
        val entries = index.entries
        if (entries.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            listContainer.visibility = View.GONE
            rowHolders.clear()
            cardGroup = null
            listContainer.removeAllViews()
            return
        }
        emptyView.visibility = View.GONE
        listContainer.visibility = View.VISIBLE

        val card = cardGroup ?: IosScreenChrome.createCardGroup(this).also {
            cardGroup = it
            listContainer.removeAllViews()
            listContainer.addView(it)
        }

        val total = entries.size
        while (rowHolders.size > total) {
            val removeIdx = rowHolders.lastIndex
            val rowChildIdx = removeIdx * 2
            if (rowChildIdx < card.childCount) {
                card.removeViewAt(rowChildIdx)
            }
            if (removeIdx > 0 && rowChildIdx - 1 < card.childCount) {
                card.removeViewAt(rowChildIdx - 1)
            }
            rowHolders.removeAt(removeIdx)
        }

        while (rowHolders.size < total) {
            val addIdx = rowHolders.size
            if (addIdx > 0) {
                card.addView(IosScreenChrome.createCardDivider(this))
            }
            val holder = createPhraseRowHolder()
            card.addView(holder.root)
            rowHolders.add(holder)
        }

        for (i in 0 until total) {
            val holder = rowHolders[i]
            val entry = entries[i]
            val rippleRes = IosScreenChrome.rowRippleRes(i, total)
            if (holder.boundRippleRes != rippleRes) {
                holder.root.setBackgroundResource(rippleRes)
                holder.boundRippleRes = rippleRes
            }
            if (holder.boundEntry != entry) {
                holder.phraseView.text = entry.phrase
                holder.triggerView.text = entry.trigger
                holder.boundEntry = entry
            }
        }
    }

    private fun createPhraseRowHolder(): PhraseRowHolder {
        val dp = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = (50 * dp).toInt()
            setPaddingRelative(
                (16 * dp).toInt(),
                (13 * dp).toInt(),
                (14 * dp).toInt(),
                (13 * dp).toInt(),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val phraseView = TextView(this).apply {
            setTextColor(getColor(R.color.ios_text_primary))
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(0, 0, (12 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
        }

        val triggerView = TextView(this).apply {
            setTextColor(getColor(R.color.ios_text_secondary))
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (128 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val chevron = TextView(this).apply {
            text = "›"
            setTextColor(getColor(R.color.ios_text_tertiary))
            textSize = 18f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPaddingRelative((6 * dp).toInt(), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        row.addView(phraseView)
        row.addView(triggerView)
        row.addView(chevron)
        val holder = PhraseRowHolder(row, phraseView, triggerView)
        row.setOnClickListener {
            holder.boundEntry?.let { entry -> openEditor(existing = entry) }
        }
        return holder
    }

    private fun openEditor(existing: CustomPhrase?) {
        if (!store.isHydrated || !canShowDialog) return
        showManagedDialog {
            CustomPhraseEditorDialog.show(
                context = this,
                store = store,
                existing = existing,
                onRequestDeleteConfirm = { _, onConfirmed ->
                    if (!canShowDialog) return@show
                    showManagedDialog {
                        IosScreenChrome.showIosConfirmDialog(
                            context = this,
                            titleRes = R.string.custom_phrase_delete_title,
                            messageRes = R.string.custom_phrase_delete_confirm,
                            positiveRes = R.string.custom_phrase_delete_action,
                            onConfirm = onConfirmed,
                        )
                    }
                },
            )
        }
    }
}
