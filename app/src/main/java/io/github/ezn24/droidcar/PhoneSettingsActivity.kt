package io.github.ezn24.droidcar

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.ezn24.droidcar.launcher.settings.SettingsMenus
import io.github.ezn24.droidcar.launcher.settings.SettingsToastHost

/**
 * Phone-side "car settings" second-level menu page (M3 dark):
 * lists the five settings entries; tapping one opens a content Fragment, shared with the head-unit SettingsActivity two-pane layout.
 */
class PhoneSettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.ezn24.droidcar.ui.PhoneTheme
            .apply(this)
        setContentView(R.layout.activity_phone_settings)
        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }

        val list = findViewById<RecyclerView>(R.id.menuList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = MenuAdapter()
    }

    private inner class MenuAdapter : RecyclerView.Adapter<MenuHolder>() {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): MenuHolder {
            val view = layoutInflater.inflate(R.layout.item_phone_settings_menu, parent, false)
            return MenuHolder(view)
        }

        override fun getItemCount() = SettingsMenus.ALL.size

        override fun onBindViewHolder(
            holder: MenuHolder,
            position: Int,
        ) {
            val item = SettingsMenus.ALL[position]
            holder.icon.setImageResource(item.iconRes)
            holder.title.text = item.title
            holder.desc.text = item.desc
            holder.itemView.setOnClickListener {
                SettingsContentActivity.start(this@PhoneSettingsActivity, item)
            }
            // Same connected-group segments as the Car tab (the row layout itself has no card background)
            val last = SettingsMenus.ALL.lastIndex
            val density = resources.displayMetrics.density
            val big = 22 * density
            val small = 8 * density
            val top = if (position == 0) big else small
            val bottom = if (position == last) big else small
            holder.itemView.background =
                android.graphics.drawable.GradientDrawable().apply {
                    cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                    setColor(getColor(R.color.m3_surface_low))
                    setStroke(density.toInt().coerceAtLeast(1), getColor(R.color.m3_hairline))
                }
            (holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = if (position == 0) 0 else (3 * density).toInt()
        }
    }

    private class MenuHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.menuIcon)
        val title: TextView = view.findViewById(R.id.menuTitle)
        val desc: TextView = view.findViewById(R.id.menuDesc)
    }
}

/**
 * Phone-side settings content host: carries the content Fragment shared with the head-unit two-pane layout.
 */
class SettingsContentActivity :
    AppCompatActivity(),
    SettingsToastHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Panel colors come from theme attributes (panel*): phone and head unit (portrait forwarding) both follow the phone's light/dark mode and system accent
        super.onCreate(savedInstanceState)
        val menuId = intent.getIntExtra(EXTRA_MENU, SettingsMenus.DESKTOP)
        io.github.ezn24.droidcar.ui.PhoneTheme
            .apply(this)
        setContentView(R.layout.activity_settings_content)
        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.contentTitle).text = SettingsMenus.titleOf(menuId)

        if (supportFragmentManager.findFragmentById(R.id.settingsContainer) == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settingsContainer, SettingsMenus.createFragment(menuId))
                .commit()
        }
    }

    override fun showToast(text: String) {
        android.widget.Toast
            .makeText(this, text, android.widget.Toast.LENGTH_SHORT)
            .show()
    }

    companion object {
        private const val EXTRA_MENU = "menu"

        fun start(
            context: Context,
            item: SettingsMenus.Item,
        ) {
            context.startActivity(
                Intent(context, SettingsContentActivity::class.java)
                    .putExtra(EXTRA_MENU, item.id),
            )
        }
    }
}
