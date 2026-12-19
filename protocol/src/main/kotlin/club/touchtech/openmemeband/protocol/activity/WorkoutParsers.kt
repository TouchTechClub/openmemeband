package club.touchtech.openmemeband.protocol.activity

/** What the app keeps from a workout summary. Null means invalid or not in this file version. */
public data class WorkoutSummary(
    val fileTime: Long,
    val zoneOffsetSeconds: Int,
    val fileSubtype: Int,
    /** The exact sport (spec §3.4); for the old families the file subtype is the sport. */
    val sport: Int,
    val start: Long,
    val end: Long,
    val durationS: Int?,
    val distanceM: Int?,
    val activeKcal: Int?,
    val totalKcal: Int?,
    val avgHr: Int?,
    val maxHr: Int?,
    val minHr: Int?,
    val steps: Int?,
    val avgPaceS: Int?,
    val avgSpeedKmh: Float?,
    val maxSpeedKmh: Float?,
    val avgCadence: Int?,
    val ascentM: Float?,
    val descentM: Float?,
    val aerobicEffect: Float?,
    val trainingLoad: Int?,
    val vo2max: Int?,
    val recoveryHours: Int?,
    /** Seconds in HR zones: extreme, anaerobic, aerobic, fat burn, warm-up. */
    val hrZones: List<Int>?,
    /** Lower bpm limit of each HR zone, same order as [hrZones]. */
    val hrZoneLowerLimits: List<Int>? = null,
    /** How the band set its HR zones (field 91): 0 % of max HR, 1 HR reserve, 2 custom, 3 lactate threshold. */
    val hrZoneMethod: Int? = null,
    /** Field 26, 0.0–5.0. */
    val anaerobicEffect: Float? = null,
    /** Fields 107 and 108; 0 (not set) is null. */
    val aerobicLevel: Int? = null,
    val anaerobicLevel: Int? = null,
    /** Field 109; 0 is null. */
    val vo2maxLevel: Int? = null,
    /** Field 111; 0 is null. */
    val trainingLoadLevel: Int? = null,
    /** Field 117: Vitality points earned in this workout. */
    val vitalityGain: Int? = null,
)

public data class WorkoutSample(
    val time: Long,
    val heartRate: Int?,
    /** m/s */
    val speed: Double?,
    val cadence: Int?,
    val altitudeM: Double?,
    /** Cumulative within the workout, metres. */
    val distanceM: Double?,
)

public data class WorkoutDetails(val segments: List<List<WorkoutSample>>)

public data class GpsPoint(val time: Long, val lat: Double, val lon: Double, val accuracyM: Float?, val altitudeM: Float?, val speedMs: Float?)

/** Workout files: docs/protocol/spec-activity-sleep-workouts.md §3–5. */
public object WorkoutParsers {
    private class Field(val id: Int, val size: Int, val float: Boolean, val since: Int, val conditional: Char? = null)

    /**
     * [validity] holds the validity size of every version we know, 1 up to the newest. A newer
     * version may insert or drop fields, so it is not read with the old layout (see [knownVersion]).
     */
    private class Family(val fields: String, val validity: Map<Int, Int>) {
        val newestVersion: Int = validity.keys.max()
    }

    private fun table(vararg ranges: Pair<IntRange, Int>) = ranges.flatMap { (r, n) -> r.map { it to n } }.toMap()

    private const val OUTDOOR_SPORT =
        "1:4 2:4 3:4 5:4 6:2 8:4 9:4 12:4f 13:4 14:2 16:1 17:1 18:1 19-23:4f 25:4f 27:1 28:1 29:2 30-34:4 7:2@2 4:4@3 26:4f@3 " +
            "90:1@4 C 91:1@4 92:4@4 93:2@4 94:4@4 95:4@4 96:2@4"

    private val FAMILIES: Map<Int, Family> = buildMap {
        val outdoor = Family(OUTDOOR_SPORT, table(1..3 to 4, 4..4 to 5))
        listOf(1, 2, 4, 5).forEach { put(it, outdoor) }
        put(6, Family(OUTDOOR_SPORT.replace(" 13:4 14:2", "").replace(" 96:2@4", ""), table(1..3 to 4, 4..4 to 5)))
        // Hiking is the outdoor list one version earlier: total calories from v1, field 4 and the
        // anaerobic effect from v2, the course fields from v3.
        put(15, Family(OUTDOOR_SPORT.replace("7:2@2 4:4@3 26:4f@3", "7:2 4:4@2 26:4f@2").replace("@4", "@3"), table(1..2 to 4, 3..3 to 5)))
        put(
            23,
            Family(
                "65:2 1:4 2:4 3:4 4:4 5:4 7:2 6:2 8:4 9:4 11:4f@5 12:4f 16:1 17:1 18:1 19-23:4f 25:4f 107:1@2 26:4f 108:1@2 " +
                    "163:4f@7 164:1@7 27:1 109:1@2 28:1 29:2 91:1 30-34:4 158-162:1@7 92:4 93:2 94:4 99:4f 90:1 C 110:2@2 111:1@2 " +
                    "112:4f@3 113:1@3 114:1@3 153:2@6 154:2@6 156:2@6 155:2@6 117:1@4 115:2@4 116:2@4 152:1@6 165:2@7 198:1@8",
                table(1..2 to 5, 3..5 to 6, 6..6 to 7, 7..8 to 8),
            ),
        )
        put(
            22,
            Family(
                "65:2 1:4 2:4 3:4 4:4 5:4 7:2 6:2 10:4@5 8:4 9:4 11:4f@5 12:4f 13:4 148:2@5 15:2@5 14:2 16:1 17:1 18:1 19-23:4f " +
                    "25:4f 107:1@2 26:4f 108:1@2 163:4f@7 164:1@7 27:1 109:1@2 28:1 29:2 91:1 30-34:4 158-162:1@7 166-170:4@7 " +
                    "92:4 93:2 94:4 95:4 99:4f 96:2 90:1 C L 110:2@2 111:1@2 112:4f@2 113:1@2 114:1@3 153:2@6 154:2@6 156:2@6 " +
                    "155:2@6 117:1@4 125:4@4 126:4@4 127:4@4 128:1@4 137-141:1@5 142-145:2@5 146:1@5 147:1@5 199-205:2@9 152:1@6 " +
                    "165:2@7 173:2@7 174:2@7 175:4@7 176:4@7 198:1@8 206:8@9 207:4@9",
                table(1..1 to 5, 2..3 to 6, 4..4 to 7, 5..6 to 9, 7..8 to 12, 9..9 to 13),
            ),
        )
        put(
            8,
            Family(
                "1:4 2:4 3:4 6:2 16:1 17:1 18:1 101-106:1@6 25:4f 107:1@7 28:1 29:2 30-34:4 158-162:1@11 7:2@2 4:4@3 26:4f@3 " +
                    "108:1@7 163:4f@11 164:1@11 65:2@4 90:1@5 C 91:1@5 92:4@5 93:2@5 110:2@7 111:1@7 117:1@8 118-121:2@8 " +
                    "122:4f@8 123:2@8 124:1@8 149-151:2@9 152:1@10 165:2@11 206:8@12 207:4@12",
                table(1..2 to 2, 3..5 to 3, 6..6 to 4, 7..7 to 5, 8..10 to 6, 11..12 to 7),
            ),
        )
        put(
            3,
            Family(
                "1:4 2:4 3:4 5:4 6:2 10:4@10 8:4 9:4 13:4 148:2@10 15:2@10 14:2 16:1 17:1 18:1 25:4f 107:1@7 27:1 109:1@7 28:1 " +
                    "29:2 30-34:4 158-162:1@12 166-170:4@12 7:2@2 4:4@3 26:4f@3 108:1@7 163:4f@12 164:1@12 65:2@6 90:1@4 C " +
                    "91:1@4 92:4@4 93:2@4 94:4@4 95:4@4 99:4f@6 96:2@4 100:4@5 110:2@7 111:1@7 112:4f@7 113:1@7 114:1@8 " +
                    "153:2@11 154:2@11 156:2@11 155:2@11 117:1@9 125-127:4@9 128:1@9 137-141:1@10 142-145:2@10 146:1@10 " +
                    "147:1@10 199-205:2@13 152:1@11 165:2@12 173:2@12 174:2@12 206:8@13 207:4@13",
                table(1..3 to 3, 4..5 to 4, 6..6 to 5, 7..9 to 6, 10..10 to 8, 11..11 to 9, 12..12 to 11, 13..13 to 12),
            ),
        )
        put(
            16,
            Family(
                "1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30-34:4 158-162:1@7 7:2 63:4 57:4f 64:1 4:4@2 26:4f@2 " +
                    "108:1@4 163:4f@7 164:1@7 90:1@3 C 91:1@3 92:4@3 93:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7",
                table(1..2 to 3, 3..6 to 4, 7..7 to 5),
            ),
        )
        put(
            13,
            Family(
                "1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@5 28:1 29:2 30-34:4 158-162:1@8 7:2 43-47:4 63:4 64:1 4:4@2 26:4f@2 " +
                    "108:1@5 163:4f@8 164:1@8 90:1@3 C 91:1@3 92:4@3 93:2@3 98:2@4 110:2@5 111:1@5 117:1@6 152:1@7 165:2@8",
                table(1..1 to 3, 2..4 to 4, 5..7 to 5, 8..8 to 6),
            ),
        )
        put(
            11,
            Family(
                "1:4 2:4 3:4 6:2 13:4 15:2@6 14:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30-34:4 158-162:1@7 7:2 63:4@7 64:1@7 " +
                    "4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 C 91:1@3 92:4@3 93:2@3 96:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7",
                table(1..2 to 3, 3..6 to 4, 7..7 to 6),
            ),
        )
        put(
            7,
            Family(
                "1:4 2:4 3:4 5:4@5 6:2 12:4f@5 16:1 17:1 18:1 25:4f 107:1@6 28:1 29:2 30-34:4 158-162:1@10 7:2@2 4:4@3 26:4f@3 " +
                    "108:1@6 163:4f@10 164:1@10 90:1@4 C 91:1@4 92:4@4 93:2@4 94:4@5 115:2@5 116:2@5 82:2@5 83:2@5 84:1@5 85:1@5 " +
                    "86-89:4@5 110:2@6 111:1@6 112:4f@7 113:1@7 114:1@7 153:2@9 154:2@9 156:2@9 155:2@9 27:1@7 109:1@7 117:1@8 " +
                    "129-136:4@8 152:1@9 165:2@10",
                table(1..2 to 2, 3..4 to 3, 5..6 to 5, 7..7 to 6, 8..8 to 7, 9..9 to 8, 10..10 to 9),
            ),
        )
        val swim = Family(
            "1:4 2:4 3:4 5:4 6:2 10:4@7 8:4 9:4 28:1 29:2 35:2 36:1 157:1@7 38:1 39:2 40:2 41:2 42:1 7:2@2 4:4@3 92:4@4 93:2@4 " +
                "94:4@4 95:4@4 97:2@4 25:4f@5 107:1@5 26:4f@5 108:1@5 110:2@5 111:1@5 117:1@6 152:1@7",
            table(1..1 to 2, 2..4 to 3, 5..6 to 4, 7..7 to 5),
        )
        put(9, swim)
        put(10, swim)
        put(
            14,
            Family(
                "1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30-34:4 158-162:1@7 7:2 48:4 49:4 50:4 63:4 51-55:4 64:1 " +
                    "4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 C 91:1@3 92:4@3 93:2@3 98:2@3 56:2@3 110:2@4 111:1@4 117:1@5 " +
                    "152:1@6 165:2@7",
                table(1..2 to 4, 3..6 to 5, 7..7 to 6),
            ),
        )
        put(
            12,
            Family(
                "1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30-34:4 158-162:1@7 7:2 4:4@2 26:4f@2 108:1@4 163:4f@7 " +
                    "164:1@7 90:1@3 C 91:1@3 92:4@3 93:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7",
                table(1..1 to 2, 2..3 to 3, 4..6 to 4, 7..7 to 5),
            ),
        )
    }

    private val CENSUS_FIELDS = listOf(25, 26, 27, 29, 107, 108, 109, 110, 111, 117, 152)

    private val parsedFamilies = HashMap<Int, List<Field>>()

    private fun fields(subtype: Int): List<Field>? = synchronized(parsedFamilies) {
        val family = FAMILIES[subtype] ?: return null
        parsedFamilies.getOrPut(subtype) {
            family.fields.split(" ").filter { it.isNotBlank() }.flatMap { token ->
                when (token) {
                    "C" -> listOf(Field(-1, 0, false, 0, 'C'))
                    "L" -> listOf(Field(-2, 0, false, 7, 'L'))
                    else -> {
                        val (ids, rest) = token.split(":")
                        val since = rest.substringAfter("@", "1").toInt()
                        val sizePart = rest.substringBefore("@")
                        val float = sizePart.endsWith("f")
                        val size = sizePart.removeSuffix("f").toInt()
                        val idList = if ("-" in ids) {
                            val (a, b) = ids.split("-").map(String::toInt)
                            (a..b).toList()
                        } else {
                            ids.split(",").map(String::toInt)
                        }
                        idList.map { Field(it, size, float, since) }
                    }
                }
            }
        }
    }

    /** Whether [summary] reads this family and version: versions newer than our table are left raw. */
    public fun supportsSummary(subtype: Int, version: Int): Boolean = FAMILIES[subtype]?.let { version in 1..it.newestVersion } ?: false

    public fun summary(file: ActivityFile): Parsed<WorkoutSummary>? {
        val id = file.id
        val v = id.version
        if (!supportsSummary(id.subtype, v)) return null
        val all = fields(id.subtype) ?: return null
        val present = all.filter { it.since <= v }
        val bits = present.count { it.conditional == null }
        val validitySize = FAMILIES.getValue(id.subtype).validity.getValue(v)
        check(validitySize == (bits + 7) / 8) { "workout summary ${id.subtype} v$v: validity $validitySize bytes but $bits fields" }
        val p = file.payload
        if (p.size < validitySize) return null
        val validity = p.copyOfRange(0, validitySize)
        val r = Reader(p, validitySize)
        val values = HashMap<Int, Number>()
        val invalid = HashSet<Int>()
        var bit = 0
        var field90 = 0L
        for (f in present) {
            when (f.conditional) {
                'C' -> if (field90 in setOf(252L, 253L, 255L)) r.skip(8)
                'L' -> if (field90 == 11L && id.subtype == 22) r.skip(5)
                else -> {
                    val raw: Number = if (f.float) {
                        r.f32()
                    } else {
                        when (f.size) {
                            1 -> r.u8().toLong()
                            2 -> r.u16().toLong()
                            4 -> r.u32()
                            8 -> r.u32() or (r.u32() shl 32)
                            else -> 0L.also { r.skip(f.size) }
                        }
                    }
                    if (f.id == 90) field90 = raw.toLong()
                    if (SleepParsers.bit(validity, bit)) values[f.id] = raw else invalid += f.id
                    bit++
                }
            }
        }
        val notes = if (r.remaining != 0) listOf("workout summary ${id.subtype} v$v: ${r.remaining} bytes left over") else emptyList()
        fun int(i: Int) = values[i]?.toLong()?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
        fun hr(i: Int) = int(i)?.takeIf { it in 25..250 }
        fun float(i: Int) = (values[i] as? Float)?.takeIf { it.isFinite() }
        val start = values[1]?.toLong()?.takeIf { it > 0 } ?: id.timestamp
        val end = values[2]?.toLong()?.takeIf { it >= start } ?: (start + (int(3) ?: 0))
        val zones = listOf(30, 31, 32, 33, 34).map { int(it) }
        val limits = listOf(158, 159, 160, 161, 162).map { int(it)?.takeIf { bpm -> bpm in 25..250 } }
        val distance = (if (id.subtype == 3) int(100) else null) ?: int(5)
        // Census of the training fields (spec-hrv-vo2-load.md §8.2): validity only, never values.
        val census = "workout summary ${id.subtype} v$v census: valid ${CENSUS_FIELDS.filter { it in values }.ids()}; " +
            "invalid ${CENSUS_FIELDS.filter { it in invalid }.ids()}; absent ${CENSUS_FIELDS.filter { it !in values && it !in invalid }.ids()}"
        return Parsed(
            WorkoutSummary(
                fileTime = id.timestamp,
                zoneOffsetSeconds = id.zoneOffsetSeconds,
                fileSubtype = id.subtype,
                sport = int(65)?.takeIf { it > 0 } ?: id.subtype,
                start = start,
                end = end,
                durationS = int(3),
                distanceM = distance?.takeIf { it > 0 },
                activeKcal = int(6),
                totalKcal = int(7),
                avgHr = hr(16),
                maxHr = hr(17),
                minHr = hr(18),
                steps = int(13)?.takeIf { it > 0 },
                avgPaceS = int(10)?.takeIf { it in 1..7200 },
                avgSpeedKmh = float(11)?.takeIf { it > 0 },
                maxSpeedKmh = float(12)?.takeIf { it > 0 },
                avgCadence = (int(15) ?: int(115))?.takeIf { it > 0 },
                ascentM = float(19)?.takeIf { it > 0 },
                descentM = float(20)?.takeIf { it > 0 },
                aerobicEffect = float(25)?.takeIf { it in 0.1f..5.5f },
                trainingLoad = int(110)?.takeIf { it > 0 },
                vo2max = int(27)?.takeIf { it in 10..100 },
                recoveryHours = int(29),
                hrZones = zones.takeIf { z -> z.any { it != null } }?.map { it ?: 0 },
                hrZoneLowerLimits = limits.takeIf { l -> l.all { it != null } }?.map { it ?: 0 },
                hrZoneMethod = int(91),
                anaerobicEffect = float(26)?.takeIf { it in 0f..5.5f },
                aerobicLevel = int(107)?.takeIf { it > 0 },
                anaerobicLevel = int(108)?.takeIf { it > 0 },
                vo2maxLevel = int(109)?.takeIf { it > 0 },
                trainingLoadLevel = int(111)?.takeIf { it > 0 },
                vitalityGain = int(117),
            ),
            notes,
            census,
        )
    }

    // --- details (per-second records) ---

    /**
     * Group sizes and the version each appears in; then which group is HR, distance, etc. [validity]
     * holds every version we know, 1 up to the newest: later versions change group sizes and the
     * segment header, so they are left raw. Versions up to [oneBitUntil] use the older layout
     * (spec §4.2): one validity bit per field, HR then calories, both bytes in every record.
     * Versions up to [groupHeaderUntil] have the interval segment header instead of [segmentFields]
     * (spec §4.1): a group flag and the group's record count, then any rest records.
     */
    private class DetailFamily(
        val altitudeHeader: Boolean,
        val segmentFields: List<Pair<Int, Int>>,
        val groups: List<Pair<Int, Int>>,
        val validity: Map<Int, Int>,
        val hr: Int,
        val distance: Int? = null,
        val distanceScale: Double = 0.1,
        val altitude: Int? = null,
        val speed: Int? = null,
        val cadence: Int? = null,
        val oneBitUntil: Int = 0,
        val groupHeaderUntil: Int = 0,
    ) {
        val newestVersion: Int = validity.keys.max()
    }

    private val DETAILS: Map<Int, DetailFamily> = buildMap {
        put(
            22,
            DetailFamily(
                altitudeHeader = true,
                segmentFields = listOf(1 to 1, 4 to 3, 4 to 7, 4 to 6, 2 to 6),
                groups = listOf(1 to 1, 1 to 1, 1 to 1, 1 to 1, 1 to 2, 4 to 4, 1 to 5, 1 to 5, 2 to 5, 2 to 6, 2 to 6, 2 to 8, 2 to 8),
                validity = table(1..1 to 2, 2..4 to 3, 5..5 to 5, 6..7 to 6, 8..8 to 7),
                hr = 1, distance = 3, altitude = 2, cadence = 7,
            ),
        )
        put(
            23,
            DetailFamily(
                altitudeHeader = true,
                segmentFields = listOf(1 to 1, 4 to 2, 4 to 5, 2 to 4),
                groups = listOf(1 to 1, 1 to 1, 1 to 1, 1 to 1, 2 to 3, 1 to 3),
                validity = table(1..2 to 2, 3..5 to 3),
                hr = 1, distance = 3, distanceScale = 1.0, altitude = 2, speed = 4, cadence = 5,
            ),
        )
        put(
            3,
            DetailFamily(
                altitudeHeader = false,
                segmentFields = listOf(1 to 2, 4 to 4, 4 to 8, 2 to 7),
                groups = listOf(1 to 1, 1 to 1, 1 to 1, 1 to 3, 4 to 5, 1 to 6, 1 to 6, 2 to 6, 2 to 7, 2 to 9, 2 to 9),
                validity = table(1..4 to 2, 5..5 to 3, 6..6 to 4, 7..8 to 5, 9..9 to 6),
                hr = 1, distance = 2, cadence = 6,
            ),
        )
        put(
            8,
            DetailFamily(false, listOf(1 to 2, 4 to 4), listOf(1 to 3, 1 to 3, 1 to 3, 1 to 3), table(1..2 to 1, 3..4 to 2), hr = 0, oneBitUntil = 2),
        )
        put(16, DetailFamily(false, listOf(1 to 2), emptyList(), table(1..2 to 1), hr = 0, oneBitUntil = 2, groupHeaderUntil = 1))
        put(13, DetailFamily(false, listOf(1 to 2, 4 to 3), listOf(1 to 1, 1 to 1, 1 to 1), table(1..4 to 2), hr = 0, groupHeaderUntil = 1))
        put(
            7,
            DetailFamily(
                false, listOf(1 to 3, 4 to 4), listOf(1 to 2, 1 to 2, 1 to 2, 1 to 2, 2 to 5, 2 to 6, 1 to 6),
                table(1..1 to 1, 2..4 to 2, 5..5 to 3, 6..6 to 4), hr = 1, cadence = 6, oneBitUntil = 1,
            ),
        )
    }

    /** Whether [details] reads this family and version: versions newer than our table are left raw. */
    public fun supportsDetails(subtype: Int, version: Int): Boolean = DETAILS[subtype]?.let { version in 1..it.newestVersion } ?: false

    /** Triathlon and skiing GPS files split their points into blocks (spec §5). */
    private val GPS_BLOCKS = setOf(17, 21)

    /** The GPS file versions [gps] reads, for every sport. */
    public fun supportsGps(version: Int): Boolean = version in 1..3

    public fun details(file: ActivityFile): Parsed<WorkoutDetails>? {
        val id = file.id
        val v = id.version
        if (!supportsDetails(id.subtype, v)) return null
        val fam = DETAILS.getValue(id.subtype)
        val validitySize = fam.validity.getValue(v)
        val p = file.payload
        if (p.size < validitySize) return null
        val layout = recordLayout(fam, v, p, validitySize)
        val sizes = layout.sizes
        val present = layout.present
        // Bytes per record. With every group absent a record has no bytes and no measurements.
        val recordBytes = sizes.indices.sumOf { if (present[it]) sizes[it] else 0 }
        val r = Reader(p, validitySize)
        val segments = ArrayList<List<WorkoutSample>>()
        var cumulative = 0.0
        val notes = ArrayList<String>()
        var total = 0L
        var zeroWidth = false
        try {
            // Records counted towards the current interval group (group header only).
            var inGroup = 0L
            while (r.remaining > 0) {
                var altitude = if (fam.altitudeHeader) r.f32().toDouble().takeIf { it.isFinite() && it > -500 && it < 9000 } else null
                val count = r.u32()
                val start = r.u32()
                var rest = 0L
                if (v <= fam.groupHeaderUntil) {
                    // Interval header: when the group flag is set, the group ends here and holds
                    // groupCount records; those not in its segments are rest records after this one.
                    val group = r.u8() != 0
                    val groupCount = r.u32()
                    inGroup += count
                    if (group) {
                        rest = maxOf(0L, groupCount - inGroup)
                        inGroup = 0
                    }
                } else {
                    fam.segmentFields.forEach { (size, since) -> if (v >= since) r.skip(size) }
                }
                if (count > 86_400 || rest > 86_400) {
                    notes += "workout details ${id.subtype} v$v: segment of ${maxOf(count, rest)} records"
                    break
                }
                if (recordBytes == 0) {
                    // Nothing to read and nothing to keep: the header is all there is.
                    if (count + rest > 0) zeroWidth = true
                    continue
                }
                // Both the active and the rest records have to be in the file before any is read.
                if ((count + rest) * recordBytes > r.remaining) {
                    notes += "workout details ${id.subtype} v$v: file ends mid-record"
                    break
                }
                total += count + rest
                if (total > MAX_DETAIL_SAMPLES) {
                    notes += "workout details ${id.subtype} v$v: more than $MAX_DETAIL_SAMPLES records"
                    break
                }
                fun records(n: Long, from: Long): List<WorkoutSample> {
                    val samples = ArrayList<WorkoutSample>(n.toInt())
                    for (k in 0 until n.toInt()) {
                        val raw = IntArray(sizes.size)
                        sizes.forEachIndexed { g, size ->
                            if (!present[g]) return@forEachIndexed
                            raw[g] = when (size) {
                                1 -> r.u8()
                                2 -> r.u16()
                                else -> r.u32().toInt()
                            }
                        }
                        fun valid(g: Int?) = g != null && layout.valid[g]
                        val hr = if (valid(layout.hr)) raw[layout.hr!!].takeIf { it in 25..250 } else null
                        if (valid(layout.distance)) cumulative += raw[layout.distance!!] * fam.distanceScale
                        // The segment's start altitude is only a baseline: a sample has a height
                        // only when its change and direction are valid.
                        val height = if (layout.altitudeValid && altitude != null) {
                            val b = raw[layout.altitude!!]
                            val change = (b and 0x3F) / 10.0
                            (altitude!! + if (b and 0x40 != 0) change else -change).also { altitude = it }
                        } else {
                            null
                        }
                        val speed = if (valid(layout.speed)) raw[layout.speed!!] / 10.0 / 3.6 else null
                        val cadence = if (valid(layout.cadence)) raw[layout.cadence!!].takeIf { it > 0 } else null
                        samples += WorkoutSample(from + k, hr, speed, cadence, height, if (valid(layout.distance)) cumulative else null)
                    }
                    return samples
                }
                segments += records(count, start)
                if (rest > 0) segments += records(rest, start + count)
            }
        } catch (_: IndexOutOfBoundsException) {
            notes += "workout details ${id.subtype} v$v: file ends mid-record"
        }
        if (zeroWidth) notes += "workout details ${id.subtype} v$v: records without any measurement"
        return Parsed(WorkoutDetails(segments), notes)
    }

    /** At most this many samples from one details file: two days at one a second. */
    private const val MAX_DETAIL_SAMPLES = 2 * 86_400L

    /**
     * Which bytes a record holds for this file and which values in them are valid. [present]: the
     * group's bytes are in every record; [valid]: its value may be used. The group indexes of HR,
     * distance and so on are null when the layout has no such group. [altitudeValid]: the altitude
     * group's direction and change are both valid.
     */
    private class RecordLayout(
        val sizes: List<Int>,
        val present: List<Boolean>,
        val valid: List<Boolean>,
        val hr: Int?,
        val distance: Int? = null,
        val altitude: Int? = null,
        val speed: Int? = null,
        val cadence: Int? = null,
        val altitudeValid: Boolean = false,
    )

    private fun recordLayout(fam: DetailFamily, v: Int, p: ByteArray, validitySize: Int): RecordLayout {
        if (v <= fam.oneBitUntil) {
            // One bit per field (§1.3): HR (bit 0) and calories (bit 1) take their bytes even when invalid.
            val validity = p.copyOfRange(0, validitySize)
            return RecordLayout(listOf(1, 1), listOf(true, true), listOf(SleepParsers.bit(validity, 0), SleepParsers.bit(validity, 1)), hr = 0)
        }
        // One nibble per group (§1.4): bit 3 says the bytes are there, bit 2 that the group's single
        // value is valid. The altitude byte packs three values; its direction and change use bits 1 and 0.
        val nibbles = IntArray(validitySize * 2) { i -> (Bytes.u8(p, i / 2) shr if (i % 2 == 0) 4 else 0) and 0xF }
        val present = fam.groups.mapIndexed { i, (_, since) -> i < nibbles.size && nibbles[i] and 8 != 0 && v >= since }
        val valid = present.mapIndexed { i, has -> has && nibbles[i] and 4 != 0 }
        val altitudeValid = fam.altitude?.let { present[it] && nibbles[it] and 3 == 3 } ?: false
        return RecordLayout(fam.groups.map { it.first }, present, valid, fam.hr, fam.distance, fam.altitude, fam.speed, fam.cadence, altitudeValid)
    }

    // --- GPS ---

    /**
     * The track points. Triathlon and skiing files hold blocks (a u8 leg or run type, a u32 point
     * count, then the points); their points are returned in file order, without the block type.
     */
    public fun gps(file: ActivityFile): Parsed<List<GpsPoint>>? {
        val v = file.id.version
        if (!supportsGps(v)) return null
        val p = file.payload
        if (p.isEmpty()) return Parsed(emptyList())
        val validity = p.copyOfRange(0, 1)
        if (!(0..2).all { SleepParsers.bit(validity, it) } && p.size > 1) return Parsed(emptyList(), listOf("GPS v$v without time or position"))
        val size = when (v) { 1 -> 12; 2 -> 18; else -> 26 }
        val r = Reader(p, 1)
        val out = ArrayList<GpsPoint>()
        if (file.id.subtype !in GPS_BLOCKS) {
            while (r.remaining >= size) point(r, v, validity)?.let { out += it }
            return Parsed(out)
        }
        val notes = ArrayList<String>()
        while (r.remaining > 0) {
            if (r.remaining < 5) {
                notes += "GPS ${file.id.subtype} v$v: ${r.remaining} stray bytes after the last block"
                break
            }
            r.skip(1)
            val count = r.u32()
            if (count * size > r.remaining) {
                notes += "GPS ${file.id.subtype} v$v: block of $count points runs past the end"
                break
            }
            repeat(count.toInt()) { point(r, v, validity)?.let { out += it } }
        }
        return Parsed(out, notes)
    }

    /** One point of [v]'s size; null when it has no fix. */
    private fun point(r: Reader, v: Int, validity: ByteArray): GpsPoint? {
        val t = r.u32()
        val lon = r.f32().toDouble()
        val lat = r.f32().toDouble()
        var accuracy: Float? = null
        var speed: Float? = null
        var altitude: Float? = null
        if (v >= 2) {
            accuracy = r.f32().takeIf { SleepParsers.bit(validity, 3) && it.isFinite() && it > 0 }
            val word = r.u16()
            speed = ((word ushr 4) / 10f).takeIf { SleepParsers.bit(validity, 4) }
        }
        if (v >= 3) {
            altitude = r.f32().takeIf { SleepParsers.bit(validity, 6) && it.isFinite() }
            r.f32()
        }
        if (lat == 0.0 && lon == 0.0) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return GpsPoint(t, lat, lon, accuracy, altitude, speed)
    }
}
