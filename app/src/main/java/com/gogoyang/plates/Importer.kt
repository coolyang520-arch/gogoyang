package com.gogoyang.plates

/**
 * Reading the plate and time of a first-round ticket photo from the handheld unit.
 *
 * File name, e.g. QB098054090105PMDA-3863_1.jpg  = unit QB09, officer 8054, 09:01:05, plate MDA-3863
 *                 QB178054D100245BRE-5972_1.jpg  = unit QB17, officer 8054, type D, 10:02:45, plate BRE-5972
 * Info bar at the bottom of the photo, e.g. "MDA-3863 QB098054090105P 2026/11/09 09:01".
 */
object Importer {
    data class Ticket(val plate: String, val hhmmss: String?, val date: String? = null)

    private val nameRe = Regex(
        "^[A-Z0-9]{4}\\d{4}(?:[A-Z](\\d{6})|(\\d{6}).)([A-Z0-9]{1,4}-[A-Z0-9]{1,4})_\\d+\\.(?:jpe?g|png)$",
        RegexOption.IGNORE_CASE
    )

    /** Plate (without hyphen) and HHMMSS from the file name, or null when the name has another shape. */
    fun fromName(path: String): Ticket? {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val m = nameRe.find(name) ?: return null
        val time = m.groupValues[1].ifEmpty { m.groupValues[2] }
        val plate = PlateLogic.normalize(m.groupValues[3])
        if (plate.length < 4 || !validTime(time)) return null
        return Ticket(plate, time)
    }

    private val barPlateRe = Regex("\\b([A-Z0-9]{2,4})\\s*-\\s*([A-Z0-9]{2,4})\\b")
    private val dateRe = Regex("(20\\d{2})\\s*/\\s*(\\d{1,2})\\s*/\\s*(\\d{1,2})")
    private val timeRe = Regex("\\b(\\d{1,2})\\s*:\\s*(\\d{2})(?:\\s*:\\s*(\\d{2}))?\\b")
    // Ticket number: unit (2 letters + 2 digits), officer (4 digits), optional type letter, HHMMSS
    private val ticketNoRe = Regex("[A-Z]{2}\\d{2}\\d{4}[A-Z]?(\\d{6})")

    /** Plate, date (yyyy-MM-dd) and time from the text the recogniser read in the info bar. */
    fun fromBar(text: String): Ticket? {
        val t = text.uppercase().replace('\n', ' ')
        val pm = barPlateRe.find(t) ?: return null
        val plate = fixPlate(pm.groupValues[1], pm.groupValues[2]) ?: return null
        val d = dateRe.find(t)?.let { "%s-%02d-%02d".format(it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
        // Prefer the seconds-exact time inside the ticket number; else the HH:MM shown in the bar.
        val fromNo = ticketNoRe.findAll(t.replace(" ", "")).map { it.groupValues[1] }.firstOrNull { validTime(it) }
        val tm = fromNo ?: timeRe.find(t)?.let {
            "%02d%s%s".format(it.groupValues[1].toInt(), it.groupValues[2], it.groupValues[3].ifEmpty { "00" })
        }?.takeIf { validTime(it) }
        return Ticket(plate, tm, d)
    }

    /** Apply the plate rules to a recognised "XXX-YYYY": a group with letters never holds 0 or 1. */
    fun fixPlate(a: String, b: String): String? {
        val out = listOf(a, b).map { g ->
            // O and I alone don't decide: "8O3" is a digit group read with a letter O.
            val hasLetter = g.any { it in 'A'..'Z' && it != 'O' && it != 'I' }
            if (hasLetter) g.replace('0', 'O').replace('1', 'I')
            else g.replace('O', '0').replace('I', '1')
        }
        val p = out[0] + out[1]
        return if (p.length in 5..7 && p.all { it in 'A'..'Z' || it in '0'..'9' }) p else null
    }

    private fun validTime(s: String): Boolean =
        s.length == 6 && s.all { it.isDigit() } &&
            s.substring(0, 2).toInt() < 24 && s.substring(2, 4).toInt() < 60 && s.substring(4, 6).toInt() < 60
}
