package com.piperostool

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.card.MaterialCardView

class BetaFragment : Fragment() {
    private var pager: ViewPager2? = null
    private var appsTab: TextView? = null
    private var gamesTab: TextView? = null
    private var utilityTab: TextView? = null
    private var pageCallback: ViewPager2.OnPageChangeCallback? = null
    private var tabIndicatorInitialized = false
    private val authListener = com.google.firebase.auth.FirebaseAuth.AuthStateListener {
        val recycler = pager?.getChildAt(0) as? RecyclerView
        recycler?.findViewHolderForAdapterPosition(2)?.itemView?.let(::stylePhoneAssistant)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_beta, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val viewPager = view.findViewById<ViewPager2>(R.id.betaPager)
        val apps = view.findViewById<TextView>(R.id.betaTabApps)
        val games = view.findViewById<TextView>(R.id.betaTabGames)
        val utility = view.findViewById<TextView>(R.id.betaTabUtility)
        pager = viewPager
        com.google.firebase.auth.FirebaseAuth.getInstance().addAuthStateListener(authListener)
        appsTab = apps
        gamesTab = games
        utilityTab = utility
        pageCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateTabStyles(position)
            }
        }.also(viewPager::registerOnPageChangeCallback)
        viewPager.adapter = BetaContentAdapter()
        viewPager.setCurrentItem(0, false)
        apps.setOnClickListener { viewPager.setCurrentItem(0, true) }
        games.setOnClickListener { viewPager.setCurrentItem(1, true) }
        utility.setOnClickListener { viewPager.setCurrentItem(2, true) }
        updateTabStyles(0)
        viewPager.post { updateTabStyles(viewPager.currentItem) }
    }

    override fun onResume() {
        super.onResume()
        pager?.post { updateTabStyles(pager?.currentItem ?: 0) }
        val recycler = pager?.getChildAt(0) as? RecyclerView
        recycler?.findViewHolderForAdapterPosition(2)?.itemView?.let(::stylePhoneAssistant)
    }

    override fun onDestroyView() {
        com.google.firebase.auth.FirebaseAuth.getInstance().removeAuthStateListener(authListener)
        pageCallback?.let { pager?.unregisterOnPageChangeCallback(it) }
        pager?.adapter = null
        pager = null
        pageCallback = null
        appsTab = null
        gamesTab = null
        utilityTab = null
        tabIndicatorInitialized = false
        super.onDestroyView()
    }

    private fun updateTabStyles(position: Int) {
        val context = context ?: return
        val density = resources.displayMetrics.density
        val surface = PiperModernUi.surfaceColor(context)
        val accent = PiperModernUi.accentColor(context)
        val secondary = PiperModernUi.secondaryTextColor(context)
        val root = view ?: return
        val bar = root.findViewById<FrameLayout>(R.id.betaTabBar)
        val options = root.findViewById<LinearLayout>(R.id.betaTabOptions)
        val indicator = root.findViewById<View>(R.id.betaTabIndicator)
        val tabs = listOfNotNull(appsTab, gamesTab, utilityTab)
        val selectedTab = tabs.getOrNull(position) ?: return
        bar.background = segmentDrawable(
            ColorUtils.blendARGB(surface, accent, 0.045f),
            ColorUtils.setAlphaComponent(accent, 34),
            18f * density,
            density.toInt().coerceAtLeast(1)
        )
        indicator.background = segmentDrawable(
            surface,
            ColorUtils.setAlphaComponent(accent, 45),
            14f * density,
            density.toInt().coerceAtLeast(1)
        )
        tabs.forEachIndexed { index, tab ->
            val selected = index == position
            tab.background = null
            tab.setTextColor(if (selected) accent else secondary)
            tab.isSelected = selected
            tab.isActivated = selected
        }

        bar.post {
            if (!isAdded || options.width <= 0 || selectedTab.width <= 0) return@post
            val rowWidth = selectedTab.width
            val rowHeight = selectedTab.height
            val inset = (3f * density).toInt().coerceAtLeast(1)
            if (rowWidth <= inset * 2 || rowHeight <= inset * 2) return@post
            indicator.layoutParams = (indicator.layoutParams as FrameLayout.LayoutParams).apply {
                width = rowWidth - inset * 2
                height = rowHeight - inset * 2
                gravity = Gravity.TOP or Gravity.START
                leftMargin = options.paddingLeft + inset
                topMargin = options.paddingTop + inset
            }
            val targetX = (selectedTab.left - options.paddingLeft).toFloat()
            if (tabIndicatorInitialized) {
                indicator.animate().cancel()
                indicator.animate()
                    .translationX(targetX)
                    .setDuration(260L)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .start()
            } else {
                indicator.translationX = targetX
                tabIndicatorInitialized = true
            }
        }
    }

    private fun segmentDrawable(fill: Int, stroke: Int, radiusPx: Float, strokePx: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusPx
            setStroke(strokePx, stroke)
        }


    private inner class BetaContentAdapter :
        RecyclerView.Adapter<BetaContentAdapter.PageHolder>() {
        private val appsPage = 0
        private val gamesPage = 1
        private val utilityPage = 2

        override fun getItemCount(): Int = 3

        override fun getItemViewType(position: Int): Int = when (position) {
            gamesPage -> gamesPage
            utilityPage -> utilityPage
            else -> appsPage
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val layout = when (viewType) {
                gamesPage -> R.layout.fragment_beta_games
                utilityPage -> R.layout.fragment_beta_utility
                else -> R.layout.fragment_beta_apps
            }
            val page = LayoutInflater.from(parent.context).inflate(layout, parent, false)
            return PageHolder(page)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val page = holder.itemView
            if (position == gamesPage) {
                styleGamesNotice(page)
                return
            }
            if (position == utilityPage) {
                stylePhoneAssistant(page)
                page.findViewById<View>(R.id.featurePhoneAssistant).setOnClickListener {
                    val openAssistant = { startActivity(Intent(requireContext(), PhoneAssistantActivity::class.java)) }
                    if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
                        AccountAccessDialog.show(requireActivity() as androidx.appcompat.app.AppCompatActivity, openAssistant)
                    } else openAssistant()
                }
                return
            }
            page.findViewById<View>(R.id.featureTurboSound).setOnClickListener {
                startActivity(Intent(requireContext(), TurboSoundActivity::class.java))
            }
            styleTurboSound(page)
            page.findViewById<View>(R.id.featureFileManager).setOnClickListener {
                startActivity(Intent(requireContext(), PiperFileManagerActivity::class.java))
            }
        }

        inner class PageHolder(view: View) : RecyclerView.ViewHolder(view)
    }

    private fun styleGamesNotice(root: View) {
        val context = root.context
        val card = root.findViewById<MaterialCardView>(R.id.betaGamesNoticeCard)
        card.setCardBackgroundColor(PiperModernUi.surfaceColor(context))
        card.strokeColor = PiperModernUi.borderColor(context)
        card.strokeWidth = (resources.displayMetrics.density).toInt().coerceAtLeast(1)
        card.radius = 20f * resources.displayMetrics.density
        card.cardElevation = 0f
        root.findViewById<TextView>(R.id.betaGamesTitle)
            .setTextColor(PiperModernUi.textColor(context))
        root.findViewById<TextView>(R.id.betaGamesMessage)
            .setTextColor(PiperModernUi.secondaryTextColor(context))
    }

    private fun stylePhoneAssistant(root: View) {
        val context = root.context
        val card = root.findViewById<MaterialCardView>(R.id.featurePhoneAssistant)
        card.setCardBackgroundColor(PiperModernUi.surfaceColor(context))
        card.strokeColor = PiperModernUi.borderColor(context)
        card.strokeWidth = (resources.displayMetrics.density).toInt().coerceAtLeast(1)
        card.radius = 20f * resources.displayMetrics.density
        card.cardElevation = 0f
        val signedIn = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null
        card.alpha = if (signedIn) 1f else 0.48f
        root.findViewById<TextView>(R.id.phoneAssistantFeatureTitle)
            .setTextColor(if (signedIn) PiperModernUi.textColor(context) else PiperModernUi.secondaryTextColor(context))
        root.findViewById<TextView>(R.id.phoneAssistantFeatureSummary)
            .setTextColor(PiperModernUi.secondaryTextColor(context))
        root.findViewById<android.widget.ImageView>(R.id.phoneAssistantFeatureIconImage).imageTintList =
            android.content.res.ColorStateList.valueOf(if (signedIn) PiperModernUi.accentColor(context) else android.graphics.Color.GRAY)
        PiperModernUi.watch(requireActivity())
    }

    private fun styleTurboSound(root: View) {
        val context = root.context
        val card = root.findViewById<MaterialCardView>(R.id.featureTurboSound)
        card.setCardBackgroundColor(PiperModernUi.surfaceColor(context))
        card.strokeColor = PiperModernUi.borderColor(context)
        card.strokeWidth = (resources.displayMetrics.density).toInt().coerceAtLeast(1)
        card.radius = 20f * resources.displayMetrics.density
        card.cardElevation = 0f
        root.findViewById<TextView>(R.id.turboSoundFeatureTitle).setTextColor(PiperModernUi.textColor(context))
        root.findViewById<TextView>(R.id.turboSoundFeatureSummary).setTextColor(PiperModernUi.secondaryTextColor(context))
        root.findViewById<android.widget.ImageView>(R.id.turboSoundFeatureIconImage).imageTintList =
            android.content.res.ColorStateList.valueOf(PiperModernUi.accentColor(context))
        PiperModernUi.watch(requireActivity())
    }
}
