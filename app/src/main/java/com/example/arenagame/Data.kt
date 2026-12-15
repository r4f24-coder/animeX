package com.example.arenagame

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SkillDef(
    val id: String,
    val name: String,
    val type: String,
    val damage: Float,
    val cooldown: Float,
    val range: Float,
    val duration: Float,
    val speed: Float,
    val lifetime: Float,
    val size: Float,
    val distance: Float,
    val knockback: Float,
    val color: Int
)

data class CharacterDef(
    val id: String,
    val name: String,
    val color: Int,
    val maxHp: Float,
    val speed: Float,
    val jumpPower: Float,
    val width: Float,
    val height: Float,
    val basicAttack: String,
    val skills: List<String>,
    val sprite: String?
)

class ButtonDef(
    val id: String,
    var x: Float,
    var y: Float,
    val radius: Float,
    val label: String,
    val action: String
)

class JoystickDef(var x: Float, var y: Float, val radius: Float)

class LayoutDef(val joystick: JoystickDef, val buttons: List<ButtonDef>) {
    fun toJson(): String {
        val root = JSONObject()
        root.put(
            "joystick",
            JSONObject()
                .put("x", joystick.x.toDouble())
                .put("y", joystick.y.toDouble())
                .put("radius", joystick.radius.toDouble())
        )
        val arr = JSONArray()
        for (b in buttons) {
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("x", b.x.toDouble())
                    .put("y", b.y.toDouble())
                    .put("radius", b.radius.toDouble())
                    .put("label", b.label)
                    .put("action", b.action)
            )
        }
        root.put("buttons", arr)
        return root.toString(2)
    }
}

private fun JSONObject.f(name: String, def: Float): Float =
    optDouble(name, def.toDouble()).toFloat()

private fun parseColor(s: String, def: Int): Int =
    try {
        Color.parseColor(s)
    } catch (e: Exception) {
        def
    }

class GameData(
    val characters: Map<String, CharacterDef>,
    val skills: Map<String, SkillDef>,
    val playerId: String,
    val enemyId: String
) {
    companion object {
        fun load(ctx: Context): GameData {
            val am = ctx.assets
            fun read(path: String): String = am.open(path).bufferedReader().use { it.readText() }

            val skills = LinkedHashMap<String, SkillDef>()
            val so = JSONObject(read("skills.json"))
            for (id in so.keys()) {
                val o = so.getJSONObject(id)
                skills[id] = SkillDef(
                    id = id,
                    name = o.optString("name", id),
                    type = o.optString("type", "melee"),
                    damage = o.f("damage", 10f),
                    cooldown = o.f("cooldown", 1f),
                    range = o.f("range", 80f),
                    duration = o.f("duration", 0.2f),
                    speed = o.f("speed", 800f),
                    lifetime = o.f("lifetime", 1f),
                    size = o.f("size", 14f),
                    distance = o.f("distance", 300f),
                    knockback = o.f("knockback", 30f),
                    color = parseColor(o.optString("color", "#FFFFFF"), Color.WHITE)
                )
            }

            val chars = LinkedHashMap<String, CharacterDef>()
            val files = (am.list("characters") ?: emptyArray()).filter { it.endsWith(".json") }.sorted()
            for (fn in files) {
                val o = JSONObject(read("characters/$fn"))
                val id = o.optString("id", fn.removeSuffix(".json"))
                val skillList = ArrayList<String>()
                val sk = o.optJSONArray("skills")
                if (sk != null) {
                    for (i in 0 until sk.length()) skillList.add(sk.getString(i))
                }
                chars[id] = CharacterDef(
                    id = id,
                    name = o.optString("name", id),
                    color = parseColor(o.optString("color", "#FFFFFF"), Color.WHITE),
                    maxHp = o.f("maxHp", 1000f),
                    speed = o.f("speed", 400f),
                    jumpPower = o.f("jumpPower", 900f),
                    width = o.f("width", 70f),
                    height = o.f("height", 130f),
                    basicAttack = o.optString("basicAttack", "punch"),
                    skills = skillList,
                    sprite = if (o.has("sprite")) o.getString("sprite") else null
                )
            }
            if (chars.isEmpty()) throw IllegalStateException("Tidak ada karakter di assets/characters")

            val g = JSONObject(read("game.json"))
            val first = chars.keys.first()
            val second = chars.keys.drop(1).firstOrNull() ?: first
            val pid = g.optString("player", first).let { if (chars.containsKey(it)) it else first }
            val eid = g.optString("enemy", second).let { if (chars.containsKey(it)) it else second }
            return GameData(chars, skills, pid, eid)
        }
    }
}

object LayoutStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "layout.json")

    fun parse(text: String): LayoutDef {
        val o = JSONObject(text)
        val j = o.getJSONObject("joystick")
        val joy = JoystickDef(
            j.getDouble("x").toFloat(),
            j.getDouble("y").toFloat(),
            j.getDouble("radius").toFloat()
        )
        val arr = o.getJSONArray("buttons")
        val list = ArrayList<ButtonDef>()
        for (i in 0 until arr.length()) {
            val b = arr.getJSONObject(i)
            list.add(
                ButtonDef(
                    b.getString("id"),
                    b.getDouble("x").toFloat(),
                    b.getDouble("y").toFloat(),
                    b.getDouble("radius").toFloat(),
                    b.optString("label", ""),
                    b.getString("action")
                )
            )
        }
        return LayoutDef(joy, list)
    }

    /** Pakai layout hasil edit pemain jika ada; kalau tidak, pakai assets/layout.json. */
    fun load(ctx: Context): LayoutDef {
        val f = file(ctx)
        if (f.exists()) {
            try {
                return parse(f.readText())
            } catch (e: Exception) {
                // rusak -> pakai bawaan
            }
        }
        return parse(ctx.assets.open("layout.json").bufferedReader().use { it.readText() })
    }

    fun save(ctx: Context, layout: LayoutDef) {
        file(ctx).writeText(layout.toJson())
    }

    fun reset(ctx: Context): LayoutDef {
        file(ctx).delete()
        return load(ctx)
    }
}
