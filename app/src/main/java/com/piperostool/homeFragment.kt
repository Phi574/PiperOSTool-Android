package com.piperostool

import android.os.Bundle
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.core.widget.NestedScrollView
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView

class homeFragment : Fragment() {
    private var appTab: TextView? = null
    private var gameTab: TextView? = null
    private var utilityTab: TextView? = null
    private var tabIndicatorInitialized = false
    private val authListener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { auth ->
        view?.findViewById<View>(R.id.homePiper2fa)?.alpha = if (auth.currentUser == null) 0.48f else 1f
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_home, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.google.firebase.auth.FirebaseAuth.getInstance().addAuthStateListener(authListener)
        appTab = view.findViewById(R.id.homeTabApps)
        gameTab = view.findViewById(R.id.homeTabGames)
        utilityTab = view.findViewById(R.id.homeTabUtility)
        appTab?.setOnClickListener { showCategory(view, 0) }
        gameTab?.setOnClickListener { showCategory(view, 1) }
        utilityTab?.setOnClickListener { showCategory(view, 2) }
        showCategory(view, 0)

        view.findViewById<View>(R.id.homePiperBrowser).setOnClickListener {
            startActivity(Intent(requireContext(), PiperBrowserActivity::class.java))
        }
        view.findViewById<View>(R.id.homeFakeMap).setOnClickListener {
            startActivity(Intent(requireContext(), FakeMapActivity::class.java))
        }
        view.findViewById<View>(R.id.homePiperQr).setOnClickListener {
            startActivity(Intent(requireContext(), PiperQrActivity::class.java))
        }
        view.findViewById<View>(R.id.homePiperMedia).setOnClickListener {
            startActivity(Intent(requireContext(), PiperMediaActivity::class.java))
        }
        view.findViewById<View>(R.id.homePiper2fa).setOnClickListener {
            val openTwoFactor = { startActivity(Intent(requireContext(), BetaTwoFactorActivity::class.java)) }
            if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
                AccountAccessDialog.show(requireActivity() as androidx.appcompat.app.AppCompatActivity, openTwoFactor)
            } else openTwoFactor()
        }
        view.findViewById<View>(R.id.homePiper2fa).alpha =
            if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) 0.48f else 1f
        view.findViewById<View>(R.id.homePiperRemote).setOnClickListener {
            startActivity(Intent(requireContext(), PiperRemoteActivity::class.java))
        }
        view.findViewById<View>(R.id.homePiperAdb).setOnClickListener {
            startActivity(Intent(requireContext(), com.piperostool.privileged.ui.PiperAdbActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        view?.findViewById<View>(R.id.homePiper2fa)?.alpha =
            if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) 0.48f else 1f
    }

    override fun onDestroyView() {
        com.google.firebase.auth.FirebaseAuth.getInstance().removeAuthStateListener(authListener)
        appTab = null
        gameTab = null
        utilityTab = null
        tabIndicatorInitialized = false
        super.onDestroyView()
    }

    private fun showCategory(root: View, category: Int) {
        val appIds = listOf(R.id.homePiperBrowser, R.id.homePiperQr, R.id.homePiperMedia, R.id.homePiper2fa)
        val utilityIds = listOf(R.id.homeFakeMap, R.id.homePiperRemote, R.id.homePiperAdb)
        appIds.forEach { root.findViewById<View>(it).visibility = if (category == 0) View.VISIBLE else View.GONE }
        utilityIds.forEach { root.findViewById<View>(it).visibility = if (category == 2) View.VISIBLE else View.GONE }

        val heading = root.findViewById<TextView>(R.id.homeToolsHeading)
        val headingRow = root.findViewById<View>(R.id.homeToolsHeadingRow)
        val gameNotice = root.findViewById<MaterialCardView>(R.id.homeGamesNoticeCard)
        headingRow.visibility = if (category == 1) View.GONE else View.VISIBLE
        heading.setText(if (category == 2) R.string.home_utilities_heading else R.string.home_tools_heading)
        root.findViewById<View>(R.id.homeSectionAccentBar).background = accentBarDrawable(
            PiperModernUi.accentColor(root.context), root.resources.displayMetrics.density
        )
        gameNotice.visibility = if (category == 1) View.VISIBLE else View.GONE
        root.findViewById<NestedScrollView>(R.id.homeContentScroll).scrollTo(0, 0)
        updateTabStyles(category)
        styleGamesNotice(root)
    }

    private fun updateTabStyles(position: Int) {
        val context = context ?: return
        val density = resources.displayMetrics.density
        val surface = PiperModernUi.surfaceColor(context)
        val accent = PiperModernUi.accentColor(context)
        val secondary = PiperModernUi.secondaryTextColor(context)
        val root = view ?: return
        val bar = root.findViewById<FrameLayout>(R.id.homeTabBar)
        val options = root.findViewById<LinearLayout>(R.id.homeTabOptions)
        val indicator = root.findViewById<View>(R.id.homeTabIndicator)
        val tabs = listOfNotNull(appTab, gameTab, utilityTab)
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

    private fun styleGamesNotice(root: View) {
        val context = root.context
        val card = root.findViewById<MaterialCardView>(R.id.homeGamesNoticeCard)
        card.setCardBackgroundColor(PiperModernUi.surfaceColor(context))
        card.strokeColor = PiperModernUi.borderColor(context)
        card.strokeWidth = resources.displayMetrics.density.toInt().coerceAtLeast(1)
        card.radius = 20f * resources.displayMetrics.density
        card.cardElevation = 0f
        root.findViewById<TextView>(R.id.homeGamesTitle)
            .setTextColor(PiperModernUi.textColor(context))
        root.findViewById<TextView>(R.id.homeGamesMessage)
            .setTextColor(PiperModernUi.secondaryTextColor(context))
    }

    private fun accentBarDrawable(color: Int, density: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = 2f * density
    }
}
