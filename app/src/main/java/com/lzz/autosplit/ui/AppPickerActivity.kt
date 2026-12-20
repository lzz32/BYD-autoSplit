package com.lzz.autosplit.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.lzz.autosplit.R

/**
 * 应用选择页（需求 3）。
 * 点「查询已安装应用」后列出所有带 MAIN/LAUNCHER 的应用；
 * 直接使用其 LAUNCHER Activity 作为 `am start -n pkg/act` 的入口。
 */
class AppPickerActivity : Activity() {

    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_LABEL = "label"
        const val EXTRA_ACT = "act"
    }

    private class Item(val label: String, val pkg: String, val act: String)

    private val all = ArrayList<Item>()
    private val shown = ArrayList<Item>()

    private lateinit var lv: ListView
    private lateinit var etSearch: EditText
    private lateinit var tvCount: TextView
    private lateinit var adapter: Adapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_picker)

        lv = findViewById(R.id.lvApps)
        etSearch = findViewById(R.id.etSearch)
        tvCount = findViewById(R.id.tvCount)

        adapter = Adapter()
        lv.adapter = adapter

        findViewById<Button>(R.id.btnQuery).setOnClickListener { load() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString() ?: "")
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        lv.setOnItemClickListener { _, _, position, _ ->
            val item = shown[position]
            val data = Intent()
                .putExtra(EXTRA_PKG, item.pkg)
                .putExtra(EXTRA_LABEL, item.label)
                .putExtra(EXTRA_ACT, item.act)
            setResult(RESULT_OK, data)
            finish()
        }

        tvCount.text = "点击「查询已安装应用」开始扫描"
    }

    private fun load() {
        tvCount.text = "扫描中…"
        all.clear()
        try {
            val pm = packageManager
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(main, 0)
            val seen = HashSet<String>()
            for (ri in list) {
                val pkg = ri.activityInfo.packageName ?: continue
                if (pkg == packageName) continue
                if (!seen.add(pkg)) continue
                val label = try {
                    ri.loadLabel(pm)?.toString() ?: pkg
                } catch (e: Exception) {
                    pkg
                }
                all.add(Item(label, pkg, ri.activityInfo.name))
            }
            all.sortBy { it.label }
        } catch (e: Exception) {
            tvCount.text = "扫描失败：${e.message}"
            return
        }
        filter(etSearch.text?.toString() ?: "")
    }

    private fun filter(key: String) {
        shown.clear()
        val k = key.trim().lowercase()
        if (k.isEmpty()) {
            shown.addAll(all)
        } else {
            for (it in all) {
                if (it.label.lowercase().contains(k) || it.pkg.lowercase().contains(k)) shown.add(it)
            }
        }
        adapter.notifyDataSetChanged()
        tvCount.text = "共 ${shown.size} 个可启动应用（点一下选中）"
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount(): Int = shown.size

        override fun getItem(position: Int): Any = shown[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_app, parent, false)
            val item = shown[position]
            v.findViewById<TextView>(R.id.tvLabel).text = item.label
            v.findViewById<TextView>(R.id.tvPkg).text = "${item.pkg}/${item.act}"
            val iv = v.findViewById<ImageView>(R.id.ivIcon)
            try {
                iv.setImageDrawable(packageManager.getApplicationIcon(item.pkg))
            } catch (e: Exception) {
                iv.setImageDrawable(null)
            }
            return v
        }
    }
}
