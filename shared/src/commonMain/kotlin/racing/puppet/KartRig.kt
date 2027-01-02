package racing.puppet

/**
 * The bones of one kart model: the text of its .rig file, which tools/models/build_karts.py writes next to the model.
 * Places are in the kart's own space: x to the left, y up, z ahead, from the point on the ground under its middle.
 */
class KartRig(text: String) {
    /** The driver: duck, pig, frog or cow. */
    var kind = ""; private set
    val names: List<String>
    val count: Int get() = names.size

    /** For each bone the bone it sits on, or -1. A bone always comes after the one it sits on. */
    internal val parent: IntArray

    /** For each bone the place it turns around: x, y, z. */
    internal val pivot: FloatArray
    private val points = HashMap<String, FloatArray>()
    private val numbers = HashMap<String, Float>()

    init {
        val bones = ArrayList<String>()
        val parents = ArrayList<String>()
        val pivots = ArrayList<Float>()
        for (line in text.lineSequence()) {
            val words = line.trim().split(' ').filter { it.isNotEmpty() }
            when (words.firstOrNull()) {
                "kind" -> kind = words[1]
                "bone" -> {
                    bones += words[1]
                    parents += words[2]
                    for (k in 3..5) pivots += words[k].toFloat()
                }
                "point" -> points[words[1]] = FloatArray(3) { words[2 + it].toFloat() }
                "number" -> numbers[words[1]] = words[2].toFloat()
            }
        }
        names = bones
        pivot = pivots.toFloatArray()
        parent = IntArray(bones.size) { if (parents[it] == "-") -1 else bones.indexOf(parents[it]) }
        for (i in parent.indices) require(parent[i] < i) { "Bone ${bones[i]} comes before the bone it sits on" }
    }

    /** The number of a bone. Every kart has all of them, though a driver without a tail leaves its tail bones empty. */
    fun bone(name: String): Int = names.indexOf(name).also { require(it >= 0) { "No bone $name" } }

    internal fun point(name: String): FloatArray = requireNotNull(points[name]) { "No point $name" }
    internal fun number(name: String): Float = requireNotNull(numbers[name]) { "No number $name" }
    internal fun x(bone: Int) = pivot[bone * 3]
    internal fun y(bone: Int) = pivot[bone * 3 + 1]
    internal fun z(bone: Int) = pivot[bone * 3 + 2]
}
