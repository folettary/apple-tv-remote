package app.tvremote.ui

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * Santa, his sleigh and six reindeer. Bodies are painted once; what gallops, waves and flaps is
 * put together again every frame, from [still] pictures and a few lines.
 */

private fun Pen.deerBody(far: Boolean) {
    val v = if (far) 0x6d4a35 else 0x9a6a45; val light = if (far) 0x8d6b50 else 0xd6b086; val horn = if (far) 0x8f7c62 else 0xe6d2a8; val red = 0xc6353f
    solid("M-13-7C-10-11 0-10 7-10 11-11 13-16 15-21L20-20C20-13 18-5 13-1 8 2.5-4 2-10 1-14 0-15-4-13-7Z", v)
    path("M-9 0C-3 2 7 2.2 12-1 8-1.5-3-2-9 0Z", light); path("M13-13C13-9 14-5 12-3 17-5 19-11 19.5-15Z", light, 0.8f); path("M-13-7C-17-9-18-6-16-3-15-2-13-3-13-5Z", light)
    solid("M14-20C14-25 18-26 21-24.5 25-23 29-20 29-18 29-16 26-15.500 23-16 19-16 15-16 14-20Z", v); path("M23-16C26-15.5 29-16 29-18 28-19.5 25-19.5 23-18Z", light); path("M15-23C11-25 9-25 9-23.5 10-21.5 13-21 15.5-21Z", v)
    flat(21.2f, -21.7f, 0.8f, 0x140f1c); flat(21.5f, -22f, 0.28f, Snow)
    for (e in floatArrayOf(0f, 2.6f)) { c.save(); c.translate(e, 0f); outline("M17-25C14-30 13-33 16-38M14.7-30.5C11-31 10-33 10-35M14.5-33.5C18-34 19.5-35 20-37", horn, 1.1f); c.restore() }
    line(red, 1.7f, 7f, -10f, 10f, 1f); line(red, 1.4f, -5f, -9.5f, -4f, 1.2f); line(red, 1.1f, -14f, -5f, 9f, -5.5f); dot(11f, -3f, 1.5f, 0xf3cc62); flat(29f, -18.2f, 1f, 0x1d1420)
}

private fun HouseScene.deer(x: Float, y: Float, ph: Float, far: Boolean, red: Boolean) = pen.at(x, y, 1f, sin(ph) * 0.06f) {
    val v = tonight(if (far) 0x6d4a35 else 0x9a6a45); val hoof = tonight(0x2c2230)
    fun leg(hx: Float, p: Float, back: Boolean) {
        val q = sin(p) * 0.95f + (if (back) 0.15f else -0.15f); val lift = max(0f, cos(p)); val bend = if (back) 0.25f + 0.85f * lift else -0.15f - 1.1f * lift
        val kx = hx + sin(q) * 7; val ky = 1 + cos(q) * 7; val fx = kx + sin(q - bend) * 7.5f; val fy = ky + cos(q - bend) * 7.5f
        pen.line(v, 3f, hx, -1f, kx, ky); pen.line(v, 1.7f, kx, ky, fx, fy); pen.line(hoof, 2f, between(kx, fx, 0.86f), between(ky, fy, 0.86f), fx, fy)
    }
    leg(-9f, ph + 0.5f, true); leg(9f, ph + 2.6f, false)
    still(if (far) "deer-far" else "deer", -20f, -41f, 52f, 46f, moonlit) { deerBody(far) }
    leg(-10.5f, ph, true); leg(10.5f, ph + 2.1f, false)
    if (red) { pen.glow(29f, -18.3f, 15f, 0xff3b30, 0.95f); pen.flat(29f, -18.2f, 1.9f, 0xff4a40); pen.flat(28.5f, -18.9f, 0.6f, 0xffd6cf) }
}

/** Heading right, the sleigh at 0; about 190 wide with the reindeer. */
internal fun HouseScene.santa() {
    fun x(i: Int) = 50f + i * 36
    fun y(i: Int) = -6 - i * 2.6f + sin(s * 7.5f + i * 1.4f) * 1.8f
    for (i in 2 downTo 0) deer(x(i) + 5, y(i) - 4, s * 9 + i * 1.3f + 0.8f, true, false)
    val rein = tonight(0x8a3a34)
    var px = 17f; var py = -13f
    for (i in 0 until 3) { pen.line(rein, 0.8f, px, py, x(i) - 8, y(i) - 7); px = x(i) + 14; py = y(i) - 13; pen.line(rein, 0.8f, x(i) - 8, y(i) - 7, px, py) }
    for (i in 2 downTo 0) deer(x(i), y(i), s * 9 + i * 1.3f, false, i == 2)
    val red = 0xcf2f3c; val fur = 0xfbf7f0; val gold = 0xf0c055; val glove = 0x2f6b45
    pen.at(0f, sin(s * 3.1f) * 0.8f, 1f, sin(s * 2.2f) * 0.02f) {
        still("santa-back", -42f, -44f, 78f, 64f, moonlit) {
            for ((v, w) in listOf(darker(gold, 0.3f) to 2.6f, lighter(gold, 0.25f) to 1f)) outline("M-33 17H15C28 17 33 9 30 3 28 0 24 1 25 4", v, w)
            for (a in floatArrayOf(-23f, 7f)) { line(gold, 1.3f, a - 3, 8f, a, 17f); line(gold, 1.3f, a + 3, 8f, a, 17f) }
            // The sack
            gift(-31f, -33f, 9f, 9f, 0x3f8f5c, 0xffe3a1, false); gift(-20f, -36f, 8f, 10f, 0x3f78c9, Snow, false)
            solid("M-35-6C-39-18-34-28-26-29-20-30-13-30-11-25-7-18-8-8-10-2Z", 0x8b5a38); outline("M-29-28C-32-20-32-12-30-6M-20-29C-19-20-20-12-21-6M-30-26C-24-23-17-23-11-25", 0x5f3a28, 0.7f, 0.8f)
            solid("M-10 0C-13-12-8-20 0-20.5 8-20.5 12-11 11 0Z", red); path("M-11-6H11.5L11.5-2.5H-11Z", 0x231c26); box(-1.5f, -7f, 5f, 5f, gold, 0.8f); line(fur, 2.6f, 3f, -17f, 3.4f, -7.5f)
        }
        // Waving
        pen.at(-5f, -15f, 1f, sin(s * 5) * 0.35f - 0.25f) {
            still("santa-arm", -13f, -22f, 17f, 26f, moonlit) { seg(darker(red, 0.12f), 5.6f, 0f, 0f, -6f, -6f, -7f, -12f); line(fur, 6f, -6.8f, -11.5f, -7.2f, -13.5f); dot(-7.4f, -16.5f, 2.9f, glove); line(glove, 1.8f, -5f, -16f, -4f, -18.5f) }
        }
        // The end of his hat
        pen.at(-3f, -31f, 1f, sin(s * 8) * 0.17f) { still("santa-hat", -13f, -7f, 16f, 13f, moonlit) { solid("M0-2C-3-6-7-5-9 0-7-2-3-2-.5 2Z", red); dot(-9f, 0f, 2.5f, fur) } }
        still("santa-front", -42f, -42f, 78f, 56f, moonlit) {
            seg(red, 5.6f, 5f, -14.5f, 10f, -8.5f, 15f, -11.5f); line(lighter(red), 1.2f, 6f, -15.5f, 11f, -10f, 0.6f); line(fur, 5.6f, 14.5f, -11.2f, 16f, -12f); dot(18f, -13f, 2.7f, glove)
            dot(2f, -25f, 5.8f, 0xf0b594); solid("M-4.5-26C-6-18-3-12 3-11.5 8-11.5 10-17 9-23.5 7-20.5 5-21.5 3.5-21.5 0-21.5-2-22-4.5-26Z", fur); outline("M-2-21C-2-17 0-14 2-13M3-20C3-17 4-15 5-13.5M6.5-20C7-18 7-16 7-15", 0xcfcbd8, 0.5f, 0.8f)
            path("M2.5-22C4-23.5 6-23 6.5-21.8 8-23 9.5-22 9.5-20.5 8-19.5 7-20 6-20.5 5-19.5 2.5-20 1.5-20.5Z", fur); dot(7.3f, -23.8f, 1.6f, 0xe58a78); flat(4.6f, -26f, 0.75f, 0x1a1420); flat(3.3f, -23.5f, 1.3f, 0xee8878, 0.6f)
            solid("M-4.5-28C-4-36 1-38.5 5-35.5 7-33.5 8-31 8-28.5Z", red); box(-5.8f, -30f, 15f, 3.8f, fur, 1.9f)
            // The sleigh's side
            solid("M-35-19C-32-20-29-14-26-9-20-3-5-2 5-4 14-6 16-13 21-16 27-19 33-14 30-10 28-7.5 25-9 25.5-12 23-10 23 9 8 10H-20C-33 9-38-7-39-15-39-18-37-19-35-19Z", 0xb8202f)
            outline("M-35-19C-32-20-29-14-26-9-20-3-5-2 5-4 14-6 16-13 21-16 27-19 33-14 30-10 28-7.5 25-9 25.5-12", gold, 1.5f)
            outline("M-31-4C-28 3-23 6-17 6.5H8C14 6 18 2 19-3M-14 2C-10-2-6-2-5 1-4.5 3.5-8 4-8 1.5M-1 1.5C3-2.5 7-2 8 .5 8.500 3 5 3.5 5 1", gold, 1f, 0.9f); egg(-12f, -1f, 20f, 3f, Snow, 0.13f)
        }
    }
}
