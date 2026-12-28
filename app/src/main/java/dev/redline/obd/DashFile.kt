package dev.redline.obd

import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dashboards as JSON: how they're stored in preferences and the file format for sharing one
 * (*.redline-dash.json):
 *
 *     {"redline": "dashboard", "version": 1, "name": "1998 Volvo S70",
 *      "pages": [{"id", "name", "tiles": [{"id", "key", "style", "wide", "warn"?, "alarm"?}]}]}
 *
 * Thresholds are in canonical units (°C, km/h, kPa). A shared dashboard carries gauge layouts
 * only: custom PIDs and DBC signals it refers to must already exist on the phone that imports
 * it, otherwise those gauges stay empty.
 */
object DashFile {
    const val EXTENSION = ".redline-dash.json"

    /** [pages] as JSON, for the preferences file and for sharing. */
    fun pagesToJson(pages: List<DashPage>): JSONArray {
        val arr = JSONArray()
        for (page in pages) {
            val tiles = JSONArray()
            for (t in page.tiles) tiles.put(JSONObject().apply {
                put("id", t.id); put("key", t.key); put("style", t.style.name); put("wide", t.wide)
                t.warn?.let { put("warn", it) }; t.alarm?.let { put("alarm", it) }
            })
            arr.put(JSONObject().apply { put("id", page.id); put("name", page.name); put("tiles", tiles) })
        }
        return arr
    }

    /** Parse pages. With [fresh] every id is replaced, for copies and imports. Throws if malformed. */
    fun pagesFromJson(arr: JSONArray, fresh: Boolean = false): List<DashPage> =
        (0 until minOf(arr.length(), 24)).map { i ->
            val o = arr.getJSONObject(i)
            val ta = o.getJSONArray("tiles")
            DashPage(
                if (fresh) Store.newId() else o.getString("id"), o.getString("name").take(40),
                (0 until minOf(ta.length(), 60)).map { j ->
                    val t = ta.getJSONObject(j)
                    Tile(
                        id = if (fresh) Store.newId() else t.getString("id"), key = t.getString("key").take(80),
                        style = runCatching { TileStyle.valueOf(t.getString("style")) }.getOrDefault(TileStyle.DIAL),
                        wide = t.optBoolean("wide"),
                        warn = if (t.has("warn")) t.getDouble("warn").takeIf { it.isFinite() } else null,
                        alarm = if (t.has("alarm")) t.getDouble("alarm").takeIf { it.isFinite() } else null,
                    )
                },
            )
        }

    /** A whole dashboard file, ready to save or share. */
    fun encode(name: String, pages: List<DashPage>): String = JSONObject().apply {
        put("redline", "dashboard"); put("version", 1); put("name", name); put("pages", pagesToJson(pages))
    }.toString(2)

    /** A shared dashboard's name and pages (with new ids), or null if [text] isn't one. */
    fun decode(text: String): Pair<String, List<DashPage>>? = runCatching {
        val o = JSONObject(text)
        if (o.optString("redline") != "dashboard") return null
        val pages = pagesFromJson(o.getJSONArray("pages"), fresh = true)
        if (pages.isEmpty()) null else o.optString("name", "Dashboard").take(60) to pages
    }.getOrNull()

    /** Copy with new ids, so the copy and the original never share page or tile ids. */
    fun copy(pages: List<DashPage>): List<DashPage> =
        pages.map { p -> p.copy(id = Store.newId(), tiles = p.tiles.map { it.copy(id = Store.newId()) }) }
}
