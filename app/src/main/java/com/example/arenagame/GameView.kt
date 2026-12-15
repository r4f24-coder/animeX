package com.example.arenagame

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random

class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private enum class State { PLAYING, OVER }

    // posisi tombol EDIT / RESET (relatif terhadap layar)
    private val gearX = 0.95f
    private val gearY = 0.14f
    private val resetX = 0.85f
    private val btnR = 0.05f

    private val lock = Any()
    private val data = GameData.load(context)
    private var layout = LayoutStore.load(context)

    private var thread: Thread? = null
    @Volatile private var running = false

    private lateinit var player: Fighter
    private lateinit var enemy: Fighter
    private val projectiles = ArrayList<Projectile>()
    private var state = State.PLAYING
    private var playerWon = false
    private var editMode = false

    // input
    private var joyPointer = -1
    private var joyX = 0f
    private var joyY = 0f
    private val buttonPointers = HashMap<Int, String>()
    private val held = HashSet<String>()
    private var dragPointer = -1
    private var dragButton: ButtonDef? = null
    private var dragJoystick = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var camX = 0f

    init {
        paint.typeface = Typeface.DEFAULT_BOLD
        holder.addCallback(this)
        newMatch()
    }

    // ------------------------------------------------------------ siklus hidup

    override fun surfaceCreated(h: SurfaceHolder) {
        running = true
        thread = Thread(this).also { it.start() }
    }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hh: Int) {}

    override fun surfaceDestroyed(h: SurfaceHolder) {
        running = false
        thread?.join()
        thread = null
    }

    override fun run() {
        var last = System.nanoTime()
        while (running) {
            val now = System.nanoTime()
            val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.033f)
            last = now

            synchronized(lock) { if (!editMode) update(dt) }

            val c = holder.lockCanvas()
            if (c == null) {
                Thread.sleep(16)
                continue
            }
            try {
                synchronized(lock) { renderFrame(c) }
            } finally {
                holder.unlockCanvasAndPost(c)
            }
            val spent = (System.nanoTime() - now) / 1_000_000
            if (spent < 16) Thread.sleep(16 - spent)
        }
    }

    // ------------------------------------------------------------ permainan

    private fun newMatch() {
        player = Fighter(data.characters.getValue(data.playerId), 300f, 1)
        enemy = Fighter(data.characters.getValue(data.enemyId), ARENA_W - 300f, -1)
        loadSprite(player)
        loadSprite(enemy)
        projectiles.clear()
        held.clear()
        buttonPointers.clear()
        joyPointer = -1
        joyX = 0f
        joyY = 0f
        state = State.PLAYING
    }

    private fun loadSprite(f: Fighter) {
        val name = f.def.sprite ?: return
        try {
            context.assets.open("sprites/$name").use { f.bitmap = BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            f.bitmap = null
        }
    }

    private fun update(dt: Float) {
        if (state != State.PLAYING) return
        val p = player
        val e = enemy

        // kontrol pemain
        val move = if (abs(joyX) < 0.2f) 0f else joyX
        p.vx = move * p.def.speed
        if (p.dashTime <= 0f && move != 0f) p.facing = if (move > 0f) 1 else -1

        for (id in held) {
            val b = layout.buttons.firstOrNull { it.id == id } ?: continue
            if (b.action == "attack") {
                tryUse(p, p.def.basicAttack, e)
            } else if (b.action == "jump") {
                if (p.y == 0f && p.dashTime <= 0f) p.vy = p.def.jumpPower
            } else if (b.action.startsWith("skill:")) {
                val i = b.action.substringAfter(':').toIntOrNull() ?: -1
                val sid = p.def.skills.getOrNull(i)
                if (sid != null) tryUse(p, sid, e)
            }
        }

        aiUpdate(e, p, dt)

        p.step(dt)
        e.step(dt)
        resolveDash(p, e)
        resolveDash(e, p)
        updateProjectiles(dt)

        if (!p.alive || !e.alive) {
            playerWon = p.alive
            state = State.OVER
            held.clear()
        }
    }

    private fun aiUpdate(e: Fighter, p: Fighter, dt: Float) {
        val dx = p.x - e.x
        val dist = abs(dx)
        if (e.dashTime <= 0f) e.facing = if (dx >= 0f) 1 else -1

        val basic = data.skills[e.def.basicAttack]
        val reach = (basic?.range ?: 90f) + e.def.width / 2f + p.def.width / 2f

        e.vx = if (e.dashTime > 0f) 0f
        else if (dist > reach * 0.8f) (if (dx > 0f) 1f else -1f) * e.def.speed * 0.6f
        else 0f

        if (e.y == 0f && Random.nextFloat() < 0.4f * dt) e.vy = e.def.jumpPower

        if (dist <= reach && Random.nextFloat() < 3f * dt) tryUse(e, e.def.basicAttack, p)

        for (sid in e.def.skills) {
            if (Random.nextFloat() > 0.8f * dt) continue
            val s = data.skills[sid] ?: continue
            val ok = when (s.type) {
                "melee" -> dist <= s.range + e.def.width / 2f + p.def.width / 2f
                "projectile" -> dist > 200f && dist < s.speed * s.lifetime
                "dash" -> dist > 150f && dist < s.distance + 100f
                else -> false
            }
            if (ok) tryUse(e, sid, p)
        }
    }

    private fun tryUse(f: Fighter, skillId: String, target: Fighter): Boolean {
        if (!f.alive || f.dashTime > 0f || f.cooldowns.containsKey(skillId)) return false
        val s = data.skills[skillId] ?: return false
        f.cooldowns[skillId] = s.cooldown
        f.facing = if (target.x >= f.x) 1 else -1

        when (s.type) {
            "melee" -> {
                f.flash = s.duration
                f.flashRange = s.range
                val b = f.bounds()
                val hit = if (f.facing > 0)
                    RectF(b.right, b.top, b.right + s.range, b.bottom)
                else
                    RectF(b.left - s.range, b.top, b.left, b.bottom)
                if (RectF.intersects(hit, target.bounds())) {
                    damage(target, s.damage, s.knockback, f.facing)
                }
            }
            "projectile" -> {
                projectiles.add(
                    Projectile(
                        f.x + f.facing * f.def.width / 2f,
                        GROUND - f.y - f.def.height * 0.6f,
                        f.facing * s.speed,
                        s,
                        f
                    )
                )
            }
            "dash" -> {
                f.dashTime = s.duration
                f.dashVx = f.facing * s.distance / max(s.duration, 0.05f)
                f.dashHitDone = false
                f.dashSkill = s
            }
        }
        return true
    }

    private fun damage(t: Fighter, dmg: Float, kb: Float, dir: Int) {
        t.hp = max(0f, t.hp - dmg)
        t.hurt = 0.15f
        t.x = (t.x + dir * kb).coerceIn(60f, ARENA_W - 60f)
    }

    private fun resolveDash(f: Fighter, target: Fighter) {
        if (f.dashTime > 0f && !f.dashHitDone) {
            val s = f.dashSkill ?: return
            if (RectF.intersects(f.bounds(), target.bounds())) {
                damage(target, s.damage, s.knockback, f.facing)
                f.dashHitDone = true
            }
        }
    }

    private fun updateProjectiles(dt: Float) {
        val iter = projectiles.iterator()
        while (iter.hasNext()) {
            val pr = iter.next()
            pr.x += pr.vx * dt
            pr.life -= dt
            val target = if (pr.owner === player) enemy else player
            val r = RectF(
                pr.x - pr.skill.size, pr.y - pr.skill.size,
                pr.x + pr.skill.size, pr.y + pr.skill.size
            )
            var remove = pr.life <= 0f || pr.x < -100f || pr.x > ARENA_W + 100f
            if (!remove && RectF.intersects(r, target.bounds())) {
                damage(target, pr.skill.damage, pr.skill.knockback, if (pr.vx > 0f) 1 else -1)
                remove = true
            }
            if (remove) iter.remove()
        }
    }

    // ------------------------------------------------------------ sentuhan

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        synchronized(lock) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val i = ev.actionIndex
                    onDown(ev.getPointerId(i), ev.getX(i), ev.getY(i))
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until ev.pointerCount) {
                        onMove(ev.getPointerId(i), ev.getX(i), ev.getY(i))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    onUp(ev.getPointerId(ev.actionIndex))
                }
                MotionEvent.ACTION_CANCEL -> clearInput()
            }
        }
        return true
    }

    private fun clearInput() {
        joyPointer = -1
        joyX = 0f
        joyY = 0f
        buttonPointers.clear()
        held.clear()
        dragPointer = -1
        dragButton = null
        dragJoystick = false
    }

    private fun onDown(id: Int, x: Float, y: Float) {
        val w = width.toFloat()
        val h = height.toFloat()

        // tombol EDIT / OK
        if (hypot(x - gearX * w, y - gearY * h) <= btnR * h) {
            editMode = !editMode
            clearInput()
            if (!editMode) LayoutStore.save(context, layout)
            return
        }
        if (editMode) {
            if (hypot(x - resetX * w, y - gearY * h) <= btnR * h) {
                layout = LayoutStore.reset(context)
                return
            }
            for (b in layout.buttons) {
                if (hypot(x - b.x * w, y - b.y * h) <= b.radius * h * 1.2f) {
                    dragPointer = id
                    dragButton = b
                    dragJoystick = false
                    return
                }
            }
            val j = layout.joystick
            if (hypot(x - j.x * w, y - j.y * h) <= j.radius * h) {
                dragPointer = id
                dragButton = null
                dragJoystick = true
            }
            return
        }

        if (state == State.OVER) {
            newMatch()
            return
        }

        val j = layout.joystick
        if (joyPointer == -1 && hypot(x - j.x * w, y - j.y * h) <= j.radius * h * 1.6f) {
            joyPointer = id
            updateJoy(x, y)
            return
        }
        for (b in layout.buttons) {
            if (hypot(x - b.x * w, y - b.y * h) <= b.radius * h * 1.2f) {
                buttonPointers[id] = b.id
                held.add(b.id)
                return
            }
        }
    }

    private fun onMove(id: Int, x: Float, y: Float) {
        if (editMode) {
            if (id == dragPointer) {
                val nx = (x / width).coerceIn(0.04f, 0.96f)
                val ny = (y / height).coerceIn(0.06f, 0.94f)
                if (dragJoystick) {
                    layout.joystick.x = nx
                    layout.joystick.y = ny
                } else {
                    dragButton?.let {
                        it.x = nx
                        it.y = ny
                    }
                }
            }
            return
        }
        if (id == joyPointer) updateJoy(x, y)
    }

    private fun onUp(id: Int) {
        if (id == joyPointer) {
            joyPointer = -1
            joyX = 0f
            joyY = 0f
        }
        buttonPointers.remove(id)?.let { held.remove(it) }
        if (id == dragPointer) {
            dragPointer = -1
            dragButton = null
            dragJoystick = false
        }
    }

    private fun updateJoy(x: Float, y: Float) {
        val j = layout.joystick
        val jr = j.radius * height
        var dx = (x - j.x * width) / jr
        var dy = (y - j.y * height) / jr
        val len = hypot(dx, dy)
        if (len > 1f) {
            dx /= len
            dy /= len
        }
        joyX = dx
        joyY = dy
    }

    // ------------------------------------------------------------ gambar

    private fun renderFrame(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawColor(Color.rgb(27, 42, 65))

        val s = h / 720f
        val viewW = w / s
        camX = (player.x - viewW / 2f).coerceIn(0f, max(0f, ARENA_W - viewW))

        c.save()
        c.scale(s, s)
        c.translate(-camX, 0f)

        paint.style = Paint.Style.FILL
        // bulan & siluet latar
        paint.color = Color.rgb(230, 230, 210)
        c.drawCircle(1450f, 130f, 60f, paint)
        paint.color = Color.rgb(36, 59, 83)
        for (i in 0..14) {
            val bh = 80f + ((i * 37) % 90)
            c.drawRect(i * 130f, GROUND - bh - 40f, i * 130f + 110f, GROUND, paint)
        }
        // tanah
        paint.color = Color.rgb(46, 74, 46)
        c.drawRect(0f, GROUND, ARENA_W, 720f, paint)
        paint.color = Color.rgb(66, 104, 66)
        c.drawRect(0f, GROUND, ARENA_W, GROUND + 10f, paint)

        drawFighter(c, enemy)
        drawFighter(c, player)

        for (pr in projectiles) {
            paint.style = Paint.Style.FILL
            paint.color = pr.skill.color
            c.drawCircle(pr.x, pr.y, pr.skill.size, paint)
        }
        c.restore()

        drawHud(c, w, h)
    }

    private fun drawFighter(c: Canvas, f: Fighter) {
        val d = f.def
        val b = f.bounds()
        paint.style = Paint.Style.FILL

        // bayangan
        paint.color = Color.argb(90, 0, 0, 0)
        c.drawOval(f.x - d.width / 2f, GROUND - 8f, f.x + d.width / 2f, GROUND + 8f, paint)

        c.save()
        c.scale(f.facing.toFloat(), 1f, f.x, 0f)

        val bmp = f.bitmap
        if (bmp != null) {
            rect.set(b.left, b.top, b.right, b.bottom)
            c.drawBitmap(bmp, null, rect, paint)
        } else {
            paint.color = if (f.hurt > 0f) Color.WHITE else d.color
            rect.set(b.left, b.top + d.height * 0.28f, b.right, b.bottom)
            c.drawRoundRect(rect, 14f, 14f, paint)
            c.drawCircle(f.x, b.top + d.height * 0.15f, d.width * 0.42f, paint)
            paint.color = if (f.hurt > 0f) Color.BLACK else Color.WHITE
            c.drawCircle(f.x + d.width * 0.18f, b.top + d.height * 0.13f, d.width * 0.08f, paint)
        }

        // efek serangan jarak dekat
        if (f.flash > 0f) {
            paint.color = Color.argb(110, 255, 255, 255)
            c.drawRect(
                b.right, b.top + d.height * 0.2f,
                b.right + f.flashRange, b.bottom - d.height * 0.1f, paint
            )
        }
        c.restore()
    }

    private fun drawHpBar(
        c: Canvas, x: Float, y: Float, bw: Float, bh: Float,
        frac: Float, name: String, fromRight: Boolean, color: Int
    ) {
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(140, 0, 0, 0)
        c.drawRect(x, y, x + bw, y + bh, paint)
        paint.color = color
        val fw = bw * frac.coerceIn(0f, 1f)
        if (fromRight) c.drawRect(x + bw - fw, y, x + bw, y + bh, paint)
        else c.drawRect(x, y, x + fw, y + bh, paint)
        paint.color = Color.WHITE
        paint.textSize = bh * 0.8f
        paint.textAlign = if (fromRight) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText(name, if (fromRight) x + bw - 8f else x + 8f, y + bh * 0.8f, paint)
    }

    private fun skillIdFor(b: ButtonDef): String? = when {
        b.action == "attack" -> player.def.basicAttack
        b.action.startsWith("skill:") ->
            player.def.skills.getOrNull(b.action.substringAfter(':').toIntOrNull() ?: -1)
        else -> null
    }

    private fun drawHud(c: Canvas, w: Float, h: Float) {
        drawHpBar(
            c, w * 0.03f, h * 0.04f, w * 0.40f, h * 0.045f,
            player.hp / player.def.maxHp, player.def.name, false, Color.rgb(80, 200, 120)
        )
        drawHpBar(
            c, w * 0.57f, h * 0.04f, w * 0.40f, h * 0.045f,
            enemy.hp / enemy.def.maxHp, enemy.def.name, true, Color.rgb(230, 90, 80)
        )

        // joystick
        val j = layout.joystick
        val jx = j.x * w
        val jy = j.y * h
        val jr = j.radius * h
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(50, 255, 255, 255)
        c.drawCircle(jx, jy, jr, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = if (editMode) Color.YELLOW else Color.argb(120, 255, 255, 255)
        c.drawCircle(jx, jy, jr, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(150, 255, 255, 255)
        c.drawCircle(jx + joyX * jr, jy + joyY * jr, jr * 0.4f, paint)

        // tombol aksi
        for (b in layout.buttons) {
            val bx = b.x * w
            val by = b.y * h
            val br = b.radius * h
            val sid = skillIdFor(b)
            val sk = if (sid != null) data.skills[sid] else null
            val usable = b.action == "jump" || sk != null

            paint.style = Paint.Style.FILL
            paint.color = when {
                !usable -> Color.argb(35, 255, 255, 255)
                held.contains(b.id) -> Color.argb(170, 255, 255, 255)
                else -> Color.argb(85, 255, 255, 255)
            }
            c.drawCircle(bx, by, br, paint)

            // bayangan cooldown
            if (sid != null && sk != null && sk.cooldown > 0f) {
                val cd = player.cooldowns[sid]
                if (cd != null) {
                    paint.color = Color.argb(150, 0, 0, 0)
                    rect.set(bx - br, by - br, bx + br, by + br)
                    c.drawArc(rect, -90f, 360f * (cd / sk.cooldown).coerceIn(0f, 1f), true, paint)
                }
            }

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = if (editMode) Color.YELLOW else Color.argb(130, 255, 255, 255)
            c.drawCircle(bx, by, br, paint)

            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = br * 0.75f
            c.drawText(b.label, bx, by + br * 0.1f, paint)
            if (sk != null && b.action != "attack") {
                paint.textSize = br * 0.28f
                c.drawText(sk.name, bx, by + br * 0.62f, paint)
            }
        }

        // tombol EDIT / OK dan RESET
        drawRoundBtn(c, gearX * w, gearY * h, btnR * h, if (editMode) "OK" else "EDIT")
        if (editMode) {
            drawRoundBtn(c, resetX * w, gearY * h, btnR * h, "RESET")
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = h * 0.045f
            c.drawText("Mode edit: geser tombol dan joystick, lalu tekan OK", w / 2f, h * 0.30f, paint)
        }

        // layar akhir
        if (state == State.OVER) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(150, 0, 0, 0)
            c.drawRect(0f, 0f, w, h, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = h * 0.14f
            c.drawText(if (playerWon) "MENANG!" else "KALAH", w / 2f, h * 0.48f, paint)
            paint.textSize = h * 0.05f
            c.drawText("Ketuk untuk main lagi", w / 2f, h * 0.60f, paint)
        }
    }

    private fun drawRoundBtn(c: Canvas, x: Float, y: Float, r: Float, label: String) {
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(130, 0, 0, 0)
        c.drawCircle(x, y, r, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = r * 0.5f
        c.drawText(label, x, y + r * 0.18f, paint)
    }
}
