package racing.core

/** What a place on the map is. The view gives each kind its own colour. */
enum class PlaceKind { FOOD, SHOP, HEALTH, MONEY, SCHOOL, WORSHIP, CIVIC, TRAIN, SIGHT, PARK }

/** A shop, school or anything else with a name, in real metres like [StreetMap]. [icon] is an emoji. */
class Place(val name: String, val kind: PlaceKind, val icon: String, val x: Float, val z: Float)

/** Finds out what a place is from the words that maps use. */
internal object PlaceKinds {
    /** The first line with a word that is part of the category wins. So special words come before general ones. */
    private val WORDS = listOf(
        "pizza" to (PlaceKind.FOOD to "🍕"),
        "falafel" to (PlaceKind.FOOD to "🧆"),
        "burger" to (PlaceKind.FOOD to "🍔"),
        "sushi japanese" to (PlaceKind.FOOD to "🍣"),
        "ice_cream frozen" to (PlaceKind.FOOD to "🍦"),
        "bakery bagel" to (PlaceKind.FOOD to "🥐"),
        "candy dessert cake donut" to (PlaceKind.FOOD to "🍩"),
        "coffee cafe tea_room" to (PlaceKind.FOOD to "☕"),
        "beer bar pub brewery" to (PlaceKind.FOOD to "🍺"),
        "juice" to (PlaceKind.FOOD to "🥤"),
        "fast_food food_truck sandwich eatery middle_eastern" to (PlaceKind.FOOD to "🥙"),
        "restaurant diner" to (PlaceKind.FOOD to "🍽"),
        "pharmacy drug" to (PlaceKind.HEALTH to "💊"),
        "veterinar" to (PlaceKind.HEALTH to "🐶"),
        "hospital" to (PlaceKind.HEALTH to "🏥"),
        "bank credit_union" to (PlaceKind.MONEY to "🏦"),
        "post_office" to (PlaceKind.CIVIC to "📮"),
        "preschool kindergarten" to (PlaceKind.SCHOOL to "🧸"),
        "school college university" to (PlaceKind.SCHOOL to "🏫"),
        "synagogue jewish_place" to (PlaceKind.WORSHIP to "🕍"),
        "mosque muslim_place" to (PlaceKind.WORSHIP to "🕌"),
        "church christian_place" to (PlaceKind.WORSHIP to "⛪"),
        "place_of_worship temple" to (PlaceKind.WORSHIP to "🛐"),
        "train_station railway" to (PlaceKind.TRAIN to "🚆"),
        "town_hall government city_hall courthouse community_center community_centre civic" to (PlaceKind.CIVIC to "🏛"),
        // OpenMapTiles puts book shops in the class "library".
        "books" to (PlaceKind.SHOP to "📖"),
        "library" to (PlaceKind.CIVIC to "📚"),
        "police" to (PlaceKind.CIVIC to "🚓"),
        "fire_station fire_department" to (PlaceKind.CIVIC to "🚒"),
        "museum monument theatre theater art_gallery cinema historic_site stadium" to (PlaceKind.SIGHT to "🎭"),
        "gas_station fuel" to (PlaceKind.SHOP to "⛽"),
        "hotel lodging hostel" to (PlaceKind.SHOP to "🛏"),
        "gym fitness sports_centre" to (PlaceKind.SHOP to "💪"),
        "hairdresser barber hair_salon" to (PlaceKind.SHOP to "💈"),
        "park garden playground plaza" to (PlaceKind.PARK to "🌳"),
        "clothing fashion apparel" to (PlaceKind.SHOP to "👕"),
        "shoe" to (PlaceKind.SHOP to "👟"),
        "flower florist" to (PlaceKind.SHOP to "💐"),
        "bookstore" to (PlaceKind.SHOP to "📖"),
        "toy" to (PlaceKind.SHOP to "🧸"),
        "pet_store animal_and_pet" to (PlaceKind.SHOP to "🐶"),
        "bicycle" to (PlaceKind.SHOP to "🚲"),
        "electronics mobile_phone" to (PlaceKind.SHOP to "📱"),
        "grocery supermarket convenience food_and_beverage market" to (PlaceKind.SHOP to "🛒"),
        "hardware" to (PlaceKind.SHOP to "🔨"),
        "store shop shopping" to (PlaceKind.SHOP to "🛍"),
    )

    /** Words that look like one of the above, but aren't. Cars can't race into a parking place either. */
    private val NOT = listOf("parking", "barrier", "barre", "marketing", "workshop", "driving_school", "bicycle_rental", "bicycle_parking", "blood_bank", "sand_pit")

    /** Null for places that nobody sees from the street, such as lawyers. */
    fun read(name: String, category: String, x: Float, z: Float): Place? {
        if (NOT.any { it in category }) return null
        val text = name.trim()
        if (text.isEmpty()) return null
        val pizza = category.contains("restaurant") && PIZZA.any { it in text.lowercase() }
        val (kind, icon) = WORDS.firstOrNull { (words, _) ->
            words.split(' ').any { word -> if (pizza) word == "pizza" else isIn(category, word) }
        }?.second ?: return null
        return Place(text, kind, icon, x, z)
    }

    /** Short words must be a whole part of the category, so a bar isn't found in "barber". */
    private fun isIn(category: String, word: String) =
        if (word.length > 4) word in category else category.split('_').any { it == word }

    private val PIZZA = listOf("pizza", "פיצה", "פיצר")
}

/**
 * Names of shops, schools and so on from a tile of the Overture Maps "places" theme (CDLA-Permissive 2.0). It knows many
 * more of them than OpenStreetMap, but some are wrong or closed, so unsure ones are left out.
 */
internal fun readPlaces(bytes: ByteArray, metres: (FloatArray) -> FloatArray): List<Place> =
    readTile(bytes, setOf("place"))["place"].orEmpty().mapNotNull { shape ->
        val name = shape.text("@name") ?: return@mapNotNull null
        if ((shape.number("confidence") ?: 0f) < SURE) return@mapNotNull null
        val at = shape.parts.firstOrNull()?.takeIf { it.size >= 2 && it[0] in 0f..4095.9f && it[1] in 0f..4095.9f } ?: return@mapNotNull null
        // For example {"primary":"pizza_restaurant","hierarchy":[...]}. The basic category only says "restaurant".
        val exact = shape.text("taxonomy")?.substringAfter("\"primary\":\"", "")?.substringBefore('"').orEmpty()
        val place = metres(floatArrayOf(at[0], at[1]))
        PlaceKinds.read(name, exact.ifEmpty { shape.text("basic_category").orEmpty() }, place[0], place[1])
            ?: PlaceKinds.read(name, shape.text("basic_category").orEmpty(), place[0], place[1])
    }

private const val SURE = 0.6f
