package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord as E
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Sports.Category

/**
 * Every sport code the band knows (summary field 65, and the file subtypes 1–25), with an
 * English name and our grouping. The table was written from the facts in
 * docs/protocol/sport-types-and-hr-zones.md.
 */
internal object SportCodes {
    private val OUTDOOR = Category.OUTDOOR_DISTANCE
    private val CARDIO = Category.INDOOR_CARDIO
    private val STRENGTH = Category.STRENGTH
    private val BALL = Category.BALL
    private val WATER = Category.WATER
    private val MIND = Category.MIND_BODY
    private val WINTER = Category.WINTER
    private val OTHER = Category.OTHER

    private class Builder {
        val map = LinkedHashMap<Int, Sports.Sport>()

        fun s(
            code: Int,
            name: String,
            @StringRes nameRes: Int,
            category: Category,
            hc: Int = E.EXERCISE_TYPE_OTHER_WORKOUT,
            gpx: String = "workout",
            tcx: String = "Other",
            outdoor: Boolean = category == Category.OUTDOOR_DISTANCE,
            distance: Boolean = category == Category.OUTDOOR_DISTANCE,
            pace: Boolean = false,
        ) {
            map[code] = Sports.Sport(name, nameRes, hc, gpx, tcx, outdoor, code, category, distance, pace)
        }

        fun run(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_RUNNING, category: Category = OUTDOOR) =
            s(code, name, nameRes, category, hc, "running", "Running", distance = true, pace = true)

        fun walk(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_WALKING, gpx: String = "walking", category: Category = OUTDOOR) =
            s(code, name, nameRes, category, hc, gpx, "Other", distance = true, pace = true)

        fun bike(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_BIKING, category: Category = OUTDOOR) =
            s(code, name, nameRes, category, hc, "cycling", "Biking", distance = true)
    }

    private val TABLE: Map<Int, Sports.Sport> = Builder().apply {
        // Common sports, and the file subtypes (layout families) that double as codes.
        run(1, "Outdoor run", R.string.sport_outdoor_run)
        walk(2, "Outdoor walk", R.string.sport_outdoor_walk)
        run(3, "Treadmill", R.string.sport_treadmill, E.EXERCISE_TYPE_RUNNING_TREADMILL, CARDIO)
        walk(4, "Trekking", R.string.sport_trekking, E.EXERCISE_TYPE_HIKING, "hiking")
        run(5, "Trail run", R.string.sport_trail_run)
        bike(6, "Outdoor cycling", R.string.sport_outdoor_cycling)
        bike(7, "Indoor cycling", R.string.sport_indoor_cycling, E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(8, "Freestyle", R.string.sport_freestyle, OTHER)
        s(9, "Pool swim", R.string.sport_pool_swim, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(10, "Open water swim", R.string.sport_open_water_swim, WATER, E.EXERCISE_TYPE_SWIMMING_OPEN_WATER, "swimming", outdoor = true, distance = true)
        s(11, "Elliptical", R.string.sport_elliptical, CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(12, "Yoga", R.string.sport_yoga, MIND, E.EXERCISE_TYPE_YOGA)
        s(13, "Rowing machine", R.string.sport_rowing_machine, CARDIO, E.EXERCISE_TYPE_ROWING_MACHINE)
        s(14, "Jump rope", R.string.sport_jump_rope, CARDIO)
        walk(15, "Hiking", R.string.sport_hiking, E.EXERCISE_TYPE_HIKING, "hiking")
        s(16, "HIIT", R.string.sport_hiit, CARDIO, E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)
        s(17, "Triathlon", R.string.sport_triathlon, OUTDOOR)
        s(18, "Ball sport", R.string.sport_ball_sport, BALL)
        s(19, "Basketball", R.string.sport_basketball, BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(20, "Golf", R.string.sport_golf, BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(21, "Skiing", R.string.sport_skiing, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(22, "Outdoor workout", R.string.sport_outdoor_workout, OUTDOOR, E.EXERCISE_TYPE_WALKING, "walking")
        s(23, "Outdoor workout", R.string.sport_outdoor_workout, OUTDOOR, E.EXERCISE_TYPE_BIKING, "cycling", "Biking")
        s(24, "Rock climbing", R.string.sport_rock_climbing, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(25, "Underwater diving", R.string.sport_underwater_diving, WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)

        // Water
        s(100, "Sailing", R.string.sport_sailing, WATER, E.EXERCISE_TYPE_SAILING, outdoor = true, distance = true)
        s(101, "Paddleboarding", R.string.sport_paddleboarding, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(102, "Water polo", R.string.sport_water_polo, WATER, E.EXERCISE_TYPE_WATER_POLO)
        s(103, "Water sports", R.string.sport_water_sports, WATER)
        s(104, "Water skiing", R.string.sport_water_skiing, WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(105, "Kayaking", R.string.sport_kayaking, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(106, "Rafting", R.string.sport_rafting, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(107, "Rowing", R.string.sport_rowing, WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(108, "Powerboating", R.string.sport_powerboating, WATER, outdoor = true, distance = true)
        s(109, "Finswimming", R.string.sport_finswimming, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(110, "Diving", R.string.sport_diving, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(111, "Artistic swimming", R.string.sport_artistic_swimming, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming")
        s(112, "Snorkeling", R.string.sport_snorkeling, WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)
        s(113, "Kitesurfing", R.string.sport_kitesurfing, WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(114, "Flowriding", R.string.sport_flowriding, WATER, E.EXERCISE_TYPE_SURFING)
        s(115, "Dragon boat", R.string.sport_dragon_boat, WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(116, "Free diving", R.string.sport_free_diving, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(117, "Scuba diving", R.string.sport_scuba_diving, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(118, "Gauge diving", R.string.sport_gauge_diving, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)

        // Outdoor
        s(200, "Rock climbing", R.string.sport_rock_climbing, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(201, "Skateboarding", R.string.sport_skateboarding, OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(202, "Roller skating", R.string.sport_roller_skating, OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(203, "Parkour", R.string.sport_parkour, OUTDOOR, distance = false)
        s(204, "ATV", R.string.sport_atv, OUTDOOR)
        s(205, "Paragliding", R.string.sport_paragliding, OUTDOOR, E.EXERCISE_TYPE_PARAGLIDING)
        bike(206, "BMX", R.string.sport_bmx)
        walk(207, "Race walk", R.string.sport_race_walk)

        // Fitness: indoor cardio
        s(300, "Stair climber", R.string.sport_stair_climber, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        s(301, "Stair climbing", R.string.sport_stair_climbing, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING)
        s(302, "Stepper", R.string.sport_stepper, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        bike(324, "Spinning", R.string.sport_spinning, E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(325, "Air walker", R.string.sport_air_walker, CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(326, "Step aerobics", R.string.sport_step_aerobics, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(310, "Aerobics", R.string.sport_aerobics, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(330, "Cardio combat", R.string.sport_cardio_combat, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(332, "Aerobic combo", R.string.sport_aerobic_combo, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        walk(333, "Indoor walking", R.string.sport_indoor_walking, category = CARDIO)
        s(399, "Indoor fitness", R.string.sport_indoor_fitness, CARDIO)

        // Fitness: strength
        s(303, "Core training", R.string.sport_core_training, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(306, "Gymnastics", R.string.sport_gymnastics, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(308, "Strength training", R.string.sport_strength_training, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(309, "Cross training", R.string.sport_cross_training, STRENGTH, E.EXERCISE_TYPE_BOOT_CAMP)
        s(311, "Physical training", R.string.sport_physical_training, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(312, "Wall ball", R.string.sport_wall_ball, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(313, "Dumbbell", R.string.sport_dumbbell, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(314, "Barbell", R.string.sport_barbell, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(315, "Weightlifting", R.string.sport_weightlifting, STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(316, "Deadlift", R.string.sport_deadlift, STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(317, "Burpee", R.string.sport_burpee, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(318, "Sit-ups", R.string.sport_sit_ups, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(319, "Functional training", R.string.sport_functional_training, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(320, "Upper body", R.string.sport_upper_body, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(321, "Lower body", R.string.sport_lower_body, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(322, "Abs", R.string.sport_abs, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(323, "Back", R.string.sport_back, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(327, "Horizontal bar", R.string.sport_horizontal_bar, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(328, "Parallel bars", R.string.sport_parallel_bars, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(331, "Battle rope", R.string.sport_battle_rope, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)

        // Fitness: mind and body
        s(304, "Flexibility", R.string.sport_flexibility, MIND, E.EXERCISE_TYPE_STRETCHING)
        s(305, "Pilates", R.string.sport_pilates, MIND, E.EXERCISE_TYPE_PILATES)
        s(307, "Stretching", R.string.sport_stretching, MIND, E.EXERCISE_TYPE_STRETCHING)
        s(329, "Mass gymnastics", R.string.sport_mass_gymnastics, MIND, E.EXERCISE_TYPE_EXERCISE_CLASS)

        // Dance
        listOf(
            Triple(400, "Square dancing", R.string.sport_square_dancing), Triple(401, "Belly dance", R.string.sport_belly_dance), Triple(402, "Ballet", R.string.sport_ballet), Triple(403, "Street dance", R.string.sport_street_dance), Triple(404, "Zumba", R.string.sport_zumba),
            Triple(405, "Folk dance", R.string.sport_folk_dance), Triple(406, "Jazz dance", R.string.sport_jazz_dance), Triple(407, "Latin dance", R.string.sport_latin_dance), Triple(408, "Hip hop", R.string.sport_hip_hop), Triple(409, "Pole dance", R.string.sport_pole_dance),
            Triple(410, "Breaking", R.string.sport_breaking), Triple(411, "Ballroom dance", R.string.sport_ballroom_dance), Triple(412, "Modern dance", R.string.sport_modern_dance), Triple(499, "Dance", R.string.sport_dance),
        ).forEach { (code, name, res) -> s(code, name, res, MIND, E.EXERCISE_TYPE_DANCING) }

        // Combat
        s(500, "Boxing", R.string.sport_boxing, OTHER, E.EXERCISE_TYPE_BOXING)
        s(501, "Wrestling", R.string.sport_wrestling, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(502, "Martial arts", R.string.sport_martial_arts, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(503, "Tai chi", R.string.sport_tai_chi, MIND, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(504, "Muay Thai", R.string.sport_muay_thai, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(505, "Judo", R.string.sport_judo, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(506, "Taekwondo", R.string.sport_taekwondo, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(507, "Karate", R.string.sport_karate, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(508, "Kickboxing", R.string.sport_kickboxing, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(509, "Kendo", R.string.sport_kendo, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(510, "Fencing", R.string.sport_fencing, OTHER, E.EXERCISE_TYPE_FENCING)
        s(511, "Jujitsu", R.string.sport_jujitsu, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)

        // Ball
        s(600, "Soccer", R.string.sport_soccer, BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(601, "Basketball", R.string.sport_basketball, BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(602, "Volleyball", R.string.sport_volleyball, BALL, E.EXERCISE_TYPE_VOLLEYBALL)
        s(603, "Baseball", R.string.sport_baseball, BALL, E.EXERCISE_TYPE_BASEBALL, outdoor = true)
        s(604, "Softball", R.string.sport_softball, BALL, E.EXERCISE_TYPE_SOFTBALL, outdoor = true)
        s(605, "American football", R.string.sport_american_football, BALL, E.EXERCISE_TYPE_FOOTBALL_AMERICAN, outdoor = true)
        s(606, "Hockey", R.string.sport_hockey, BALL)
        s(607, "Table tennis", R.string.sport_table_tennis, BALL, E.EXERCISE_TYPE_TABLE_TENNIS)
        s(608, "Badminton", R.string.sport_badminton, BALL, E.EXERCISE_TYPE_BADMINTON)
        s(609, "Tennis", R.string.sport_tennis, BALL, E.EXERCISE_TYPE_TENNIS)
        s(610, "Cricket", R.string.sport_cricket, BALL, E.EXERCISE_TYPE_CRICKET, outdoor = true)
        s(611, "Handball", R.string.sport_handball, BALL, E.EXERCISE_TYPE_HANDBALL)
        s(612, "Bowling", R.string.sport_bowling, BALL)
        s(613, "Squash", R.string.sport_squash, BALL, E.EXERCISE_TYPE_SQUASH)
        s(614, "Billiards", R.string.sport_billiards, BALL)
        s(615, "Shuttlecock", R.string.sport_shuttlecock, BALL)
        s(616, "Beach soccer", R.string.sport_beach_soccer, BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(617, "Beach volleyball", R.string.sport_beach_volleyball, BALL, E.EXERCISE_TYPE_VOLLEYBALL, outdoor = true)
        s(618, "Sepak takraw", R.string.sport_sepak_takraw, BALL)
        s(619, "Golf", R.string.sport_golf, BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(620, "Table football", R.string.sport_table_football, BALL)
        s(621, "Futsal", R.string.sport_futsal, BALL, E.EXERCISE_TYPE_SOCCER)
        s(622, "Hacky sack", R.string.sport_hacky_sack, BALL)
        s(623, "Bocce", R.string.sport_bocce, BALL)
        s(624, "Jai alai", R.string.sport_jai_alai, BALL)
        s(625, "Gateball", R.string.sport_gateball, BALL)
        s(626, "Dodgeball", R.string.sport_dodgeball, BALL)
        s(627, "Shuffleboard", R.string.sport_shuffleboard, BALL)

        // Winter
        s(700, "Ice skating", R.string.sport_ice_skating, WINTER, E.EXERCISE_TYPE_ICE_SKATING, outdoor = true, distance = true)
        s(701, "Curling", R.string.sport_curling, WINTER)
        s(702, "Other winter sports", R.string.sport_other_winter_sports, WINTER, outdoor = true)
        s(703, "Snowmobile", R.string.sport_snowmobile, WINTER, outdoor = true)
        s(704, "Ice hockey", R.string.sport_ice_hockey, WINTER, E.EXERCISE_TYPE_ICE_HOCKEY)
        s(705, "Bobsleigh", R.string.sport_bobsleigh, WINTER, outdoor = true)
        s(706, "Sledding", R.string.sport_sledding, WINTER, outdoor = true)
        s(707, "Indoor ice skating", R.string.sport_indoor_ice_skating, WINTER, E.EXERCISE_TYPE_ICE_SKATING)
        s(708, "Snowboarding", R.string.sport_snowboarding, WINTER, E.EXERCISE_TYPE_SNOWBOARDING, outdoor = true, distance = true)
        s(709, "Skiing", R.string.sport_skiing, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(710, "Cross-country skiing", R.string.sport_cross_country_skiing, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)

        // Leisure
        s(800, "Archery", R.string.sport_archery, OTHER)
        s(801, "Darts", R.string.sport_darts, OTHER)
        s(802, "Horse riding", R.string.sport_horse_riding, OTHER, outdoor = true)
        s(803, "Tug of war", R.string.sport_tug_of_war, OTHER)
        s(804, "Hula hoop", R.string.sport_hula_hoop, CARDIO)
        s(805, "Kite flying", R.string.sport_kite_flying, OTHER, outdoor = true)
        s(806, "Fishing", R.string.sport_fishing, OTHER, outdoor = true)
        s(807, "Frisbee", R.string.sport_frisbee, BALL, E.EXERCISE_TYPE_FRISBEE_DISC, outdoor = true)
        s(808, "Shuttlecock kicking", R.string.sport_shuttlecock_kicking, BALL)
        s(809, "Swinging", R.string.sport_swinging, OTHER)
        s(810, "Motion-sensing game", R.string.sport_motion_sensing_game, OTHER)
        s(811, "Esports", R.string.sport_esports, OTHER)
        s(812, "Just Dance", R.string.sport_just_dance, MIND, E.EXERCISE_TYPE_DANCING)

        // Mind sports
        s(900, "Chess", R.string.sport_chess, OTHER)
        s(901, "Checkers", R.string.sport_checkers, OTHER)
        s(902, "Go", R.string.sport_go, OTHER)
        s(903, "Bridge", R.string.sport_bridge, OTHER)
        s(904, "Board game", R.string.sport_board_game, OTHER)

        // Climbing and others outside the ranges
        s(1000, "Indoor rock climbing", R.string.sport_indoor_rock_climbing, STRENGTH, E.EXERCISE_TYPE_ROCK_CLIMBING)
        s(1001, "Outdoor rock climbing", R.string.sport_outdoor_rock_climbing, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(10000, "Equestrian", R.string.sport_equestrian, OUTDOOR)
        s(10001, "Athletics", R.string.sport_athletics, OUTDOOR, E.EXERCISE_TYPE_RUNNING, "running", "Running")
        s(10002, "Auto racing", R.string.sport_auto_racing, OTHER, outdoor = true)
    }.map

    /** Unknown codes inside a known range get the range's group. */
    private val RANGES: List<Pair<IntRange, Sports.Sport>> = listOf(
        100..199 to Sports.Sport("Water sport", R.string.sport_water_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WATER),
        200..299 to Sports.Sport("Outdoor sport", R.string.sport_outdoor_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", outdoor = true, category = OUTDOOR),
        300..399 to Sports.Sport("Fitness", R.string.sport_fitness, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = STRENGTH),
        400..499 to Sports.Sport("Dance", R.string.sport_dance, E.EXERCISE_TYPE_DANCING, "workout", "Other", category = MIND),
        500..599 to Sports.Sport("Martial arts", R.string.sport_martial_arts, E.EXERCISE_TYPE_MARTIAL_ARTS, "workout", "Other", category = OTHER),
        600..699 to Sports.Sport("Ball sport", R.string.sport_ball_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = BALL),
        700..799 to Sports.Sport("Winter sport", R.string.sport_winter_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WINTER),
        800..899 to Sports.Sport("Leisure sport", R.string.sport_leisure_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER),
        900..999 to Sports.Sport("Mind sport", R.string.sport_mind_sport, E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER),
    )

    fun byCode(code: Int): Sports.Sport? =
        TABLE[code] ?: RANGES.firstOrNull { code in it.first }?.let { (_, s) -> s.copy(code = code) }
}
