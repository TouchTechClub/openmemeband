package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ExerciseSessionRecord as E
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
            category: Category,
            hc: Int = E.EXERCISE_TYPE_OTHER_WORKOUT,
            gpx: String = "workout",
            tcx: String = "Other",
            outdoor: Boolean = category == Category.OUTDOOR_DISTANCE,
            distance: Boolean = category == Category.OUTDOOR_DISTANCE,
            pace: Boolean = false,
        ) {
            map[code] = Sports.Sport(name, hc, gpx, tcx, outdoor, code, category, distance, pace)
        }

        fun run(code: Int, name: String, hc: Int = E.EXERCISE_TYPE_RUNNING, category: Category = OUTDOOR) =
            s(code, name, category, hc, "running", "Running", distance = true, pace = true)

        fun walk(code: Int, name: String, hc: Int = E.EXERCISE_TYPE_WALKING, gpx: String = "walking", category: Category = OUTDOOR) =
            s(code, name, category, hc, gpx, "Other", distance = true, pace = true)

        fun bike(code: Int, name: String, hc: Int = E.EXERCISE_TYPE_BIKING, category: Category = OUTDOOR) =
            s(code, name, category, hc, "cycling", "Biking", distance = true)
    }

    private val TABLE: Map<Int, Sports.Sport> = Builder().apply {
        // Common sports, and the file subtypes (layout families) that double as codes.
        run(1, "Outdoor run")
        walk(2, "Outdoor walk")
        run(3, "Treadmill", E.EXERCISE_TYPE_RUNNING_TREADMILL, CARDIO)
        walk(4, "Trekking", E.EXERCISE_TYPE_HIKING, "hiking")
        run(5, "Trail run")
        bike(6, "Outdoor cycling")
        bike(7, "Indoor cycling", E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(8, "Freestyle", OTHER)
        s(9, "Pool swim", WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(10, "Open water swim", WATER, E.EXERCISE_TYPE_SWIMMING_OPEN_WATER, "swimming", outdoor = true, distance = true)
        s(11, "Elliptical", CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(12, "Yoga", MIND, E.EXERCISE_TYPE_YOGA)
        s(13, "Rowing machine", CARDIO, E.EXERCISE_TYPE_ROWING_MACHINE)
        s(14, "Jump rope", CARDIO)
        walk(15, "Hiking", E.EXERCISE_TYPE_HIKING, "hiking")
        s(16, "HIIT", CARDIO, E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)
        s(17, "Triathlon", OUTDOOR)
        s(18, "Ball sport", BALL)
        s(19, "Basketball", BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(20, "Golf", BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(21, "Skiing", WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(22, "Outdoor workout", OUTDOOR, E.EXERCISE_TYPE_WALKING, "walking")
        s(23, "Outdoor workout", OUTDOOR, E.EXERCISE_TYPE_BIKING, "cycling", "Biking")
        s(24, "Rock climbing", OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(25, "Underwater diving", WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)

        // Water
        s(100, "Sailing", WATER, E.EXERCISE_TYPE_SAILING, outdoor = true, distance = true)
        s(101, "Paddleboarding", WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(102, "Water polo", WATER, E.EXERCISE_TYPE_WATER_POLO)
        s(103, "Water sports", WATER)
        s(104, "Water skiing", WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(105, "Kayaking", WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(106, "Rafting", WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(107, "Rowing", WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(108, "Powerboating", WATER, outdoor = true, distance = true)
        s(109, "Finswimming", WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(110, "Diving", WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(111, "Artistic swimming", WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming")
        s(112, "Snorkeling", WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)
        s(113, "Kitesurfing", WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(114, "Flowriding", WATER, E.EXERCISE_TYPE_SURFING)
        s(115, "Dragon boat", WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(116, "Free diving", WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(117, "Scuba diving", WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(118, "Gauge diving", WATER, E.EXERCISE_TYPE_SCUBA_DIVING)

        // Outdoor
        s(200, "Rock climbing", OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(201, "Skateboarding", OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(202, "Roller skating", OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(203, "Parkour", OUTDOOR, distance = false)
        s(204, "ATV", OUTDOOR)
        s(205, "Paragliding", OUTDOOR, E.EXERCISE_TYPE_PARAGLIDING)
        bike(206, "BMX")
        walk(207, "Race walk")

        // Fitness: indoor cardio
        s(300, "Stair climber", CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        s(301, "Stair climbing", CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING)
        s(302, "Stepper", CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        bike(324, "Spinning", E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(325, "Air walker", CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(326, "Step aerobics", CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(310, "Aerobics", CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(330, "Cardio combat", CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(332, "Aerobic combo", CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        walk(333, "Indoor walking", category = CARDIO)
        s(399, "Indoor fitness", CARDIO)

        // Fitness: strength
        s(303, "Core training", STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(306, "Gymnastics", STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(308, "Strength training", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(309, "Cross training", STRENGTH, E.EXERCISE_TYPE_BOOT_CAMP)
        s(311, "Physical training", STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(312, "Wall ball", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(313, "Dumbbell", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(314, "Barbell", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(315, "Weightlifting", STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(316, "Deadlift", STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(317, "Burpee", STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(318, "Sit-ups", STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(319, "Functional training", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(320, "Upper body", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(321, "Lower body", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(322, "Abs", STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(323, "Back", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(327, "Horizontal bar", STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(328, "Parallel bars", STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(331, "Battle rope", STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)

        // Fitness: mind and body
        s(304, "Flexibility", MIND, E.EXERCISE_TYPE_STRETCHING)
        s(305, "Pilates", MIND, E.EXERCISE_TYPE_PILATES)
        s(307, "Stretching", MIND, E.EXERCISE_TYPE_STRETCHING)
        s(329, "Mass gymnastics", MIND, E.EXERCISE_TYPE_EXERCISE_CLASS)

        // Dance
        listOf(
            400 to "Square dancing", 401 to "Belly dance", 402 to "Ballet", 403 to "Street dance", 404 to "Zumba",
            405 to "Folk dance", 406 to "Jazz dance", 407 to "Latin dance", 408 to "Hip hop", 409 to "Pole dance",
            410 to "Breaking", 411 to "Ballroom dance", 412 to "Modern dance", 499 to "Dance",
        ).forEach { (code, name) -> s(code, name, MIND, E.EXERCISE_TYPE_DANCING) }

        // Combat
        s(500, "Boxing", OTHER, E.EXERCISE_TYPE_BOXING)
        s(501, "Wrestling", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(502, "Martial arts", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(503, "Tai chi", MIND, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(504, "Muay Thai", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(505, "Judo", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(506, "Taekwondo", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(507, "Karate", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(508, "Kickboxing", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(509, "Kendo", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(510, "Fencing", OTHER, E.EXERCISE_TYPE_FENCING)
        s(511, "Jujitsu", OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)

        // Ball
        s(600, "Soccer", BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(601, "Basketball", BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(602, "Volleyball", BALL, E.EXERCISE_TYPE_VOLLEYBALL)
        s(603, "Baseball", BALL, E.EXERCISE_TYPE_BASEBALL, outdoor = true)
        s(604, "Softball", BALL, E.EXERCISE_TYPE_SOFTBALL, outdoor = true)
        s(605, "American football", BALL, E.EXERCISE_TYPE_FOOTBALL_AMERICAN, outdoor = true)
        s(606, "Hockey", BALL)
        s(607, "Table tennis", BALL, E.EXERCISE_TYPE_TABLE_TENNIS)
        s(608, "Badminton", BALL, E.EXERCISE_TYPE_BADMINTON)
        s(609, "Tennis", BALL, E.EXERCISE_TYPE_TENNIS)
        s(610, "Cricket", BALL, E.EXERCISE_TYPE_CRICKET, outdoor = true)
        s(611, "Handball", BALL, E.EXERCISE_TYPE_HANDBALL)
        s(612, "Bowling", BALL)
        s(613, "Squash", BALL, E.EXERCISE_TYPE_SQUASH)
        s(614, "Billiards", BALL)
        s(615, "Shuttlecock", BALL)
        s(616, "Beach soccer", BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(617, "Beach volleyball", BALL, E.EXERCISE_TYPE_VOLLEYBALL, outdoor = true)
        s(618, "Sepak takraw", BALL)
        s(619, "Golf", BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(620, "Table football", BALL)
        s(621, "Futsal", BALL, E.EXERCISE_TYPE_SOCCER)
        s(622, "Hacky sack", BALL)
        s(623, "Bocce", BALL)
        s(624, "Jai alai", BALL)
        s(625, "Gateball", BALL)
        s(626, "Dodgeball", BALL)
        s(627, "Shuffleboard", BALL)

        // Winter
        s(700, "Ice skating", WINTER, E.EXERCISE_TYPE_ICE_SKATING, outdoor = true, distance = true)
        s(701, "Curling", WINTER)
        s(702, "Other winter sports", WINTER, outdoor = true)
        s(703, "Snowmobile", WINTER, outdoor = true)
        s(704, "Ice hockey", WINTER, E.EXERCISE_TYPE_ICE_HOCKEY)
        s(705, "Bobsleigh", WINTER, outdoor = true)
        s(706, "Sledding", WINTER, outdoor = true)
        s(707, "Indoor ice skating", WINTER, E.EXERCISE_TYPE_ICE_SKATING)
        s(708, "Snowboarding", WINTER, E.EXERCISE_TYPE_SNOWBOARDING, outdoor = true, distance = true)
        s(709, "Skiing", WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(710, "Cross-country skiing", WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)

        // Leisure
        s(800, "Archery", OTHER)
        s(801, "Darts", OTHER)
        s(802, "Horse riding", OTHER, outdoor = true)
        s(803, "Tug of war", OTHER)
        s(804, "Hula hoop", CARDIO)
        s(805, "Kite flying", OTHER, outdoor = true)
        s(806, "Fishing", OTHER, outdoor = true)
        s(807, "Frisbee", BALL, E.EXERCISE_TYPE_FRISBEE_DISC, outdoor = true)
        s(808, "Shuttlecock kicking", BALL)
        s(809, "Swinging", OTHER)
        s(810, "Motion-sensing game", OTHER)
        s(811, "Esports", OTHER)
        s(812, "Just Dance", MIND, E.EXERCISE_TYPE_DANCING)

        // Mind sports
        s(900, "Chess", OTHER)
        s(901, "Checkers", OTHER)
        s(902, "Go", OTHER)
        s(903, "Bridge", OTHER)
        s(904, "Board game", OTHER)

        // Climbing and others outside the ranges
        s(1000, "Indoor rock climbing", STRENGTH, E.EXERCISE_TYPE_ROCK_CLIMBING)
        s(1001, "Outdoor rock climbing", OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(10000, "Equestrian", OUTDOOR)
        s(10001, "Athletics", OUTDOOR, E.EXERCISE_TYPE_RUNNING, "running", "Running")
        s(10002, "Auto racing", OTHER, outdoor = true)
    }.map

    /** Unknown codes inside a known range get the range's group. */
    private val RANGES: List<Pair<IntRange, Sports.Sport>> = listOf(
        100..199 to Sports.Sport("Water sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WATER),
        200..299 to Sports.Sport("Outdoor sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", outdoor = true, category = OUTDOOR),
        300..399 to Sports.Sport("Fitness", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = STRENGTH),
        400..499 to Sports.Sport("Dance", E.EXERCISE_TYPE_DANCING, "workout", "Other", category = MIND),
        500..599 to Sports.Sport("Martial arts", E.EXERCISE_TYPE_MARTIAL_ARTS, "workout", "Other", category = OTHER),
        600..699 to Sports.Sport("Ball sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = BALL),
        700..799 to Sports.Sport("Winter sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WINTER),
        800..899 to Sports.Sport("Leisure sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER),
        900..999 to Sports.Sport("Mind sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER),
    )

    fun byCode(code: Int): Sports.Sport? =
        TABLE[code] ?: RANGES.firstOrNull { code in it.first }?.let { (_, s) -> s.copy(code = code) }
}
