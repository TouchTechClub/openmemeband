package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.Sports.Category

/** Icons for particular sport codes; everything else gets its category's icon. */
private val BY_CODE: Map<Int, Int> = buildMap {
    fun icon(icon: Int, vararg codes: Int) = codes.forEach { code -> put(code, icon) }
    icon(R.drawable.ic_directions_run, 1, 3, 5, 10001)
    icon(R.drawable.ic_directions_walk, 2, 22, 333)
    icon(R.drawable.ic_nordic_walking, 207, 11, 325)
    icon(R.drawable.ic_hiking, 4, 15)
    icon(R.drawable.ic_directions_bike, 6, 23, 206)
    icon(R.drawable.ic_pedal_bike, 7, 324)
    icon(R.drawable.ic_fitness_center, 8, 303, 308, 309, 311, 312, 313, 314, 315, 316, 317, 318, 319, 320, 321, 322, 323, 331, 399)
    icon(R.drawable.ic_pool, 9, 10, 102, 103, 109, 111)
    icon(R.drawable.ic_self_improvement, 12, 304, 305, 307, 503)
    icon(R.drawable.ic_rowing, 13, 107, 115)
    icon(R.drawable.ic_sprint, 14, 17)
    icon(R.drawable.ic_local_fire_department, 16, 310, 326, 330, 332)
    icon(R.drawable.ic_sports_basketball, 19, 601)
    icon(R.drawable.ic_sports_golf, 20, 619, 625)
    icon(R.drawable.ic_downhill_skiing, 21, 702, 709, 710)
    icon(R.drawable.ic_terrain, 24, 200, 1000, 1001)
    icon(R.drawable.ic_scuba_diving, 25, 110, 112, 116, 117, 118)
    icon(R.drawable.ic_sailing, 100)
    icon(R.drawable.ic_kayaking, 101, 105, 106)
    icon(R.drawable.ic_surfing, 104, 114)
    icon(R.drawable.ic_directions_boat, 108)
    icon(R.drawable.ic_kitesurfing, 113)
    icon(R.drawable.ic_skateboarding, 201)
    icon(R.drawable.ic_roller_skating, 202)
    icon(R.drawable.ic_sprint, 203)
    icon(R.drawable.ic_sports_motorsports, 204, 703, 10002)
    icon(R.drawable.ic_paragliding, 205)
    icon(R.drawable.ic_stairs, 300, 301, 302)
    icon(R.drawable.ic_sports_gymnastics, 306, 327, 328, 329, 804)
    icon(R.drawable.ic_music_note, 400, 401, 402, 403, 404, 405, 406, 407, 408, 409, 410, 411, 412, 499, 812)
    icon(R.drawable.ic_sports_mma, 500, 508)
    icon(R.drawable.ic_sports_kabaddi, 501, 803)
    icon(R.drawable.ic_sports_martial_arts, 502, 504, 505, 506, 507, 509, 511)
    icon(R.drawable.ic_swords, 510)
    icon(R.drawable.ic_sports_soccer, 600, 616, 621, 622)
    icon(R.drawable.ic_sports_volleyball, 602, 617, 618)
    icon(R.drawable.ic_sports_baseball, 603, 604)
    icon(R.drawable.ic_sports_football, 605)
    icon(R.drawable.ic_sports_hockey, 606, 704)
    icon(R.drawable.ic_sports_tennis, 607, 609, 613, 624)
    icon(R.drawable.ic_badminton, 608, 615, 808)
    icon(R.drawable.ic_sports_cricket, 610)
    icon(R.drawable.ic_sports_handball, 611, 626)
    icon(R.drawable.ic_ice_skating, 700, 707)
    icon(R.drawable.ic_sledding, 705, 706)
    icon(R.drawable.ic_snowboarding, 708)
    icon(R.drawable.ic_target, 800, 801)
    icon(R.drawable.ic_sports_esports, 810, 811)
    icon(R.drawable.ic_chess, 900, 901, 902, 903, 904)
}

@DrawableRes
private fun categoryIcon(category: Category): Int = when (category) {
    Category.OUTDOOR_DISTANCE -> R.drawable.ic_directions_run
    Category.INDOOR_CARDIO -> R.drawable.ic_local_fire_department
    Category.STRENGTH -> R.drawable.ic_fitness_center
    Category.BALL -> R.drawable.ic_sports_and_outdoors
    Category.WATER -> R.drawable.ic_waves
    Category.MIND_BODY -> R.drawable.ic_self_improvement
    Category.WINTER -> R.drawable.ic_ac_unit
    Category.OTHER -> R.drawable.ic_sports
}

/** The icon for a workout type: its own if it has one, else its category's. */
@DrawableRes
internal fun sportIcon(sport: Sports.Sport): Int = BY_CODE[sport.code] ?: categoryIcon(sport.category)

/** The filter sheet's heading for a category. */
@StringRes
internal fun categoryName(category: Category): Int = when (category) {
    Category.OUTDOOR_DISTANCE -> R.string.workouts_cat_outdoor
    Category.INDOOR_CARDIO -> R.string.workouts_cat_indoor
    Category.STRENGTH -> R.string.workouts_cat_strength
    Category.BALL -> R.string.workouts_cat_ball
    Category.WATER -> R.string.workouts_cat_water
    Category.MIND_BODY -> R.string.workouts_cat_mind_body
    Category.WINTER -> R.string.workouts_cat_winter
    Category.OTHER -> R.string.workouts_cat_other
}
