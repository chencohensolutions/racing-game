package racing.core

enum class Award { WINNER, BULLY, FOOD_FIGHTER, MOST_HONKS, WALL_HUGGER, BUMPER_CAR, DRIFT_ARTIST, DROVE_BACKWARDS, BEST_AT_BEING_LAST, TRIED_HARD }

object Awards {
    /** One joke award for each kart, by kart id. Each award is given once, except TRIED_HARD. */
    fun give(race: Race): List<Award> {
        val given = arrayOfNulls<Award>(race.karts.size)
        given[race.kartInPlace(1).id] = Award.WINNER

        fun toTheMost(award: Award, atLeast: Float, score: (Kart) -> Float) {
            val best = race.karts.filter { given[it.id] == null }.maxByOrNull(score) ?: return
            if (score(best) >= atLeast) given[best.id] = award
        }
        toTheMost(Award.BULLY, 1f) { it.stats.knockouts.toFloat() }
        toTheMost(Award.DROVE_BACKWARDS, 2f) { it.stats.backwardsSeconds }
        toTheMost(Award.FOOD_FIGHTER, 3f) { it.stats.weaponHits.toFloat() }
        toTheMost(Award.WALL_HUGGER, 3f) { it.stats.wallHits.toFloat() }
        toTheMost(Award.MOST_HONKS, 2f) { it.stats.honks.toFloat() }
        toTheMost(Award.DRIFT_ARTIST, 4f) { it.stats.driftSeconds }
        val last = race.kartInPlace(race.karts.size).id
        if (given[last] == null) given[last] = Award.BEST_AT_BEING_LAST
        toTheMost(Award.BUMPER_CAR, 5f) { it.stats.bumps.toFloat() }
        return given.map { it ?: Award.TRIED_HARD }
    }
}
