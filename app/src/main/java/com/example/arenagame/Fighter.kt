package com.example.arenagame

import android.graphics.Bitmap
import android.graphics.RectF

const val ARENA_W = 1800f
const val GROUND = 600f
const val GRAVITY = 2400f

class Fighter(val def: CharacterDef, var x: Float, var facing: Int) {
    var y = 0f          // tinggi di atas tanah
    var vy = 0f
    var vx = 0f
    var hp = def.maxHp
    val cooldowns = HashMap<String, Float>()
    var flash = 0f      // efek serangan jarak dekat
    var flashRange = 0f
    var hurt = 0f
    var dashTime = 0f
    var dashVx = 0f
    var dashHitDone = true
    var dashSkill: SkillDef? = null
    var bitmap: Bitmap? = null

    val alive: Boolean get() = hp > 0f

    fun bounds(): RectF {
        val bottom = GROUND - y
        return RectF(x - def.width / 2f, bottom - def.height, x + def.width / 2f, bottom)
    }

    fun step(dt: Float) {
        val iter = cooldowns.entries.iterator()
        while (iter.hasNext()) {
            val en = iter.next()
            val left = en.value - dt
            if (left <= 0f) iter.remove() else en.setValue(left)
        }
        if (flash > 0f) flash -= dt
        if (hurt > 0f) hurt -= dt

        if (dashTime > 0f) {
            dashTime -= dt
            x += dashVx * dt
        } else {
            x += vx * dt
        }
        x = x.coerceIn(60f, ARENA_W - 60f)

        if (y > 0f || vy > 0f) {
            vy -= GRAVITY * dt
            y += vy * dt
            if (y <= 0f) {
                y = 0f
                vy = 0f
            }
        }
    }
}

class Projectile(
    var x: Float,
    val y: Float,
    val vx: Float,
    val skill: SkillDef,
    val owner: Fighter
) {
    var life = skill.lifetime
}
