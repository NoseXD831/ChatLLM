package me.rerere.ai.provider

import java.math.BigInteger

private val digitsRequest = Regex(
    """(?i)^[¿¡]?(?:(?:por favor|please)[, ]+)?(?:(?:dime|dame|escribe|m[uú]estrame|cu[aá]les son|give me|show me|list|write)\s+)?""" +
        """(?:(?:los|las|the)\s+)?(?:(?:primeros|primeras|first)\s+)?([1-9]\d{0,3})\s+(?:(?:primeros|primeras)\s+)?""" +
        """(n[uú]meros?|cifras?|d[ií]gitos?|decimal(?:es)?|cifras decimales|d[ií]gitos decimales|digits?|decimal places)\s+""" +
        """(?:de|of|del)\s+(?:(?:el )?n[uú]mero\s+)?(?:pi|π)(?:[, ]+(?:por favor|please))?[?!.]*$"""
)

internal fun precisePi(request: String): String? {
    if (request.length > 160) return null
    val match = digitsRequest.matchEntire(request.trim()) ?: return null
    val count = match.groupValues[1].toInt()
    if (count > 1000) return null
    val decimals = if ("decimal" in match.groupValues[2].lowercase()) count else count - 1
    if (decimals == 0) return "3"

    // Machin's identity with 16 guard digits. Truncate the requested prefix without rounding.
    val scale = BigInteger.TEN.pow(decimals + 16)
    fun arctanInverse(denominator: Long): BigInteger {
        val x = BigInteger.valueOf(denominator)
        val square = x * x
        var numerator = scale / x
        var sum = BigInteger.ZERO
        var index = 1L
        while (numerator.signum() != 0) {
            sum += numerator / BigInteger.valueOf(index)
            numerator = -numerator / square
            index += 2
        }
        return sum
    }
    val digits = (arctanInverse(5).shiftLeft(4) - arctanInverse(239).shiftLeft(2)).toString()
    return digits.take(1) + "." + digits.substring(1, decimals + 1)
}
