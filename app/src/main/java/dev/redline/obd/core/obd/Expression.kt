package dev.redline.obd.core.obd

import java.util.concurrent.ConcurrentHashMap

/**
 * Torque-compatible equations for custom PIDs, so equations from community PID lists can be
 * pasted straight in.
 *
 * Variables: A, B, C ... Z, then AA, AB ... for the data bytes after the echoed service/PID.
 * For "221940" (service 22, PID 1940) a reply of 62 19 40 0A 3F gives A = 0x0A, B = 0x3F.
 * Variable names must be upper case.
 * Operators, lowest precedence first: |  ^ (xor)  &  << >>  + -  * / %  unary -.
 * Note that ^ is bitwise xor, not a power; use pow(x, y).
 * Bit test: {A:7} is bit 7 of A (0 or 1). Any expression works inside: {A*256+B:12}.
 * Numbers: decimal (2.5) or hex (0x1F).
 * Functions: signed(x) (8-bit two's complement), signed16/int16(x), int32(x), abs, min, max,
 * sqrt, pow, round, floor, ceil.
 * Division by zero gives NaN (shown as "—") rather than an error.
 *
 * Implemented as a small recursive-descent parser that builds a tree once; [eval] is then cheap
 * enough to run on every poll.
 */
class Expression private constructor(private val root: Node) {

    /** Evaluate against the reply's data bytes. Throws if the equation needs a byte the reply didn't have. */
    fun eval(bytes: IntArray): Double = root.eval(bytes)

    companion object {
        /** Parse [src] or throw IllegalArgumentException with a message suitable for showing to the user. */
        fun parse(src: String): Expression = Expression(Parser(src).parseAll())

        private val cache = ConcurrentHashMap<String, Expression>()

        /**
         * Like [parse], but remembers the result. Custom PIDs are evaluated on every poll cycle,
         * so parsing each equation once instead of several times a second matters. The cache is
         * keyed by the equation text, so editing an equation simply parses the new text.
         */
        fun cached(src: String): Expression = cache[src] ?: parse(src).also { if (cache.size < 512) cache[src] = it }

        /**
         * Null if [src] is a valid equation, otherwise the error message. Used by the custom PID editor as
         * you type.
         */
        fun validate(src: String): String? = try { parse(src).eval(IntArray(64) { 1 }); null } catch (e: Exception) { e.message ?: "Invalid equation" }

        /** Byte position for a variable name: A..Z = 0..25, AA..AZ = 26..51, BA.. = 52... */
        fun byteIndex(name: String): Int {
            // A..Z = 0..25, AA..AZ = 26..51, BA.. = 52..
            return if (name.length == 1) name[0] - 'A' else (name[0] - 'A' + 1) * 26 + (name[1] - 'A')
        }
    }

    // Expression tree nodes.
    private sealed interface Node { fun eval(b: IntArray): Double }
    private class Num(val v: Double) : Node { override fun eval(b: IntArray) = v }
    private class Var(val idx: Int, val name: String) : Node {
        override fun eval(b: IntArray): Double {
            if (idx >= b.size) throw IllegalStateException("Response too short for $name")
            return b[idx].toDouble()
        }
    }
    private class Bit(val v: Node, val bit: Int) : Node {
        override fun eval(b: IntArray) = ((v.eval(b).toLong() shr bit) and 1L).toDouble()
    }
    private class Neg(val v: Node) : Node { override fun eval(b: IntArray) = -v.eval(b) }
    private class Bin(val op: String, val l: Node, val r: Node) : Node {
        override fun eval(b: IntArray): Double {
            val x = l.eval(b); val y = r.eval(b)
            return when (op) {
                "+" -> x + y; "-" -> x - y; "*" -> x * y
                "/" -> if (y == 0.0) Double.NaN else x / y
                "%" -> x % y
                "&" -> (x.toLong() and y.toLong()).toDouble()
                "|" -> (x.toLong() or y.toLong()).toDouble()
                "^" -> (x.toLong() xor y.toLong()).toDouble()
                "<<" -> (x.toLong() shl y.toInt()).toDouble()
                ">>" -> (x.toLong() shr y.toInt()).toDouble()
                else -> throw IllegalStateException(op)
            }
        }
    }
    private class Fn(val name: String, val args: List<Node>) : Node {
        override fun eval(b: IntArray): Double {
            val v = args.map { it.eval(b) }
            fun arg(i: Int) = v.getOrNull(i) ?: throw IllegalArgumentException("$name needs ${i + 1} argument(s)")
            return when (name) {
                "signed" -> arg(0).toInt().let { if (it > 127) it - 256 else it }.toDouble()
                "signed16", "int16" -> arg(0).toInt().let { if (it > 32767) it - 65536 else it }.toDouble()
                "int32" -> arg(0).toLong().let { if (it > Int.MAX_VALUE) it - 4294967296L else it }.toDouble()
                "abs" -> kotlin.math.abs(arg(0))
                "min" -> minOf(arg(0), arg(1))
                "max" -> maxOf(arg(0), arg(1))
                "sqrt" -> kotlin.math.sqrt(arg(0))
                "pow" -> Math.pow(arg(0), arg(1))
                "round" -> kotlin.math.round(arg(0))
                "floor" -> kotlin.math.floor(arg(0))
                "ceil" -> kotlin.math.ceil(arg(0))
                else -> throw IllegalArgumentException("Unknown function $name")
            }
        }
    }

    /**
     * Recursive descent, one function per precedence level from [parseOr] (lowest) down to
     * [parseAtom]. Each level parses the next-higher level, then loops while its operator follows,
     * which makes every binary operator left-associative.
     */
    private class Parser(private val s: String) {
        private var i = 0

        fun parseAll(): Node {
            val n = parseOr()
            skip()
            if (i < s.length) throw IllegalArgumentException("Unexpected '${s[i]}' at ${i + 1}")
            return n
        }

        private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun peek(tok: String): Boolean { skip(); return s.startsWith(tok, i) }
        private fun eat(tok: String): Boolean { if (peek(tok)) { i += tok.length; return true }; return false }

        private fun parseOr(): Node {
            var l = parseXor()
            while (true) { if (eat("|")) l = Bin("|", l, parseXor()) else return l }
        }
        private fun parseXor(): Node {
            var l = parseAnd()
            while (true) { if (eat("^")) l = Bin("^", l, parseAnd()) else return l }
        }
        private fun parseAnd(): Node {
            var l = parseShift()
            while (true) { if (eat("&")) l = Bin("&", l, parseShift()) else return l }
        }
        private fun parseShift(): Node {
            var l = parseAdd()
            while (true) {
                l = when {
                    eat("<<") -> Bin("<<", l, parseAdd())
                    eat(">>") -> Bin(">>", l, parseAdd())
                    else -> return l
                }
            }
        }
        private fun parseAdd(): Node {
            var l = parseMul()
            while (true) {
                l = when {
                    eat("+") -> Bin("+", l, parseMul())
                    eat("-") -> Bin("-", l, parseMul())
                    else -> return l
                }
            }
        }
        private fun parseMul(): Node {
            var l = parseUnary()
            while (true) {
                l = when {
                    eat("*") -> Bin("*", l, parseUnary())
                    eat("/") -> Bin("/", l, parseUnary())
                    eat("%") -> Bin("%", l, parseUnary())
                    else -> return l
                }
            }
        }
        private fun parseUnary(): Node = when {
            eat("-") -> Neg(parseUnary())
            eat("+") -> parseUnary()
            else -> parseAtom()
        }

        private fun parseAtom(): Node {
            skip()
            if (i >= s.length) throw IllegalArgumentException("Equation ends unexpectedly")
            val c = s[i]
            if (eat("(")) {
                val n = parseOr()
                if (!eat(")")) throw IllegalArgumentException("Missing )")
                return n
            }
            if (eat("{")) {
                val v = parseOr()
                if (!eat(":")) throw IllegalArgumentException("Expected : in bit test")
                skip()
                val start = i
                while (i < s.length && s[i].isDigit()) i++
                val bit = s.substring(start, i).toIntOrNull() ?: throw IllegalArgumentException("Bad bit number")
                if (!eat("}")) throw IllegalArgumentException("Missing }")
                return Bit(v, bit)
            }
            if (c.isDigit() || c == '.') {
                val start = i
                // allow hex literals 0x..
                if (s.startsWith("0x", i) || s.startsWith("0X", i)) {
                    i += 2
                    while (i < s.length && s[i].isLetterOrDigit()) i++
                    return Num(s.substring(start + 2, i).toLong(16).toDouble())
                }
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                return Num(s.substring(start, i).toDouble())
            }
            if (c.isLetter()) {
                val start = i
                while (i < s.length && (s[i].isLetterOrDigit())) i++
                val word = s.substring(start, i)
                if (peek("(")) {
                    eat("(")
                    val args = mutableListOf<Node>()
                    if (!peek(")")) {
                        do { args += parseOr() } while (eat(","))
                    }
                    if (!eat(")")) throw IllegalArgumentException("Missing ) after $word")
                    return Fn(word.lowercase(), args)
                }
                if (word.length <= 2 && word.all { it in 'A'..'Z' }) return Var(byteIndex(word), word)
                throw IllegalArgumentException("Unknown name '$word'")
            }
            throw IllegalArgumentException("Unexpected '$c' at ${i + 1}")
        }
    }
}
