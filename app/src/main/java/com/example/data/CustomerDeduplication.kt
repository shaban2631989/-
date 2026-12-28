package com.example.data

import kotlin.math.max
import kotlin.math.min

/**
 * Arabic-aware customer name normalization, duplicate detection, and safe merge helpers.
 */

private val ARABIC_DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640\\u200B-\\u200F\\uFEFF]")
private val NON_ALNUM_ARABIC_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
private val WHITESPACE_REGEX = Regex("\\s+")
private val NON_DIGIT_REGEX = Regex("\\D")

fun normalizeArabicCustomerName(raw: String): String {
    if (raw.isBlank()) return ""
    var s = raw.trim().lowercase()
    s = ARABIC_DIACRITICS_REGEX.replace(s, "")
    s = s
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ٱ', 'ا')
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace('ؤ', 'و')
        .replace('ئ', 'ي')
        .replace('ء', ' ')
    // Common Arabic honorific spelling normalization (الحاج <-> الحج, ابو <-> أبو already normalized)
    s = NON_ALNUM_ARABIC_REGEX.replace(s, " ")
    s = WHITESPACE_REGEX.replace(s, " ").trim()
    val tokens = s.split(" ").filter { it.isNotBlank() }.map { token ->
        when (token) {
            "الحاج" -> "الحج"
            "حاج" -> "حج"
            "الاستاذ" -> "استاذ"
            "عبدالله" -> "عبد الله"
            "عبدالرحمن" -> "عبد الرحمن"
            "عبدالعزيز" -> "عبد العزيز"
            "عبدالفتاح" -> "عبد الفتاح"
            "عبدالمجيد" -> "عبد المجيد"
            "عبدالحميد" -> "عبد الحميد"
            else -> token
        }
    }
    return WHITESPACE_REGEX.replace(tokens.joinToString(" "), " ").trim()
}

/**
 * Returns a normalized digit suffix (last 10 digits when available) so "+2010..." matches "010...".
 * Returns empty string if fewer than 7 digits exist.
 */
fun normalizePhoneSuffix(raw: String): String {
    val digits = NON_DIGIT_REGEX.replace(raw, "")
    if (digits.length < 7) return ""
    return if (digits.length > 10) digits.takeLast(10) else digits
}

private fun phonesMatch(phoneA: String, phoneB: String): Boolean {
    val a = normalizePhoneSuffix(phoneA)
    val b = normalizePhoneSuffix(phoneB)
    if (a.isEmpty() || b.isEmpty()) return false
    if (a == b) return true
    val minLen = min(a.length, b.length)
    return minLen >= 9 && a.takeLast(minLen) == b.takeLast(minLen)
}

private fun levenshteinDistance(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var curr = IntArray(b.length + 1)
    for (i in a.indices) {
        curr[0] = i + 1
        for (j in b.indices) {
            val cost = if (a[i] == b[j]) 0 else 1
            curr[j + 1] = min(
                min(curr[j] + 1, prev[j + 1] + 1),
                prev[j] + cost
            )
        }
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[b.length]
}

fun customerNameSimilarity(rawA: String, rawB: String): Double {
    val a = normalizeArabicCustomerName(rawA)
    val b = normalizeArabicCustomerName(rawB)
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a == b) return 1.0

    val dist = levenshteinDistance(a, b)
    val maxLen = max(a.length, b.length)
    val editSim = 1.0 - (dist.toDouble() / maxLen.toDouble())

    // Compare compact versions without spaces (handles "ابواحمد" vs "ابو احمد")
    val compactA = a.replace(" ", "")
    val compactB = b.replace(" ", "")
    val compactDist = levenshteinDistance(compactA, compactB)
    val compactSim = 1.0 - (compactDist.toDouble() / max(compactA.length, compactB.length).toDouble())

    // Token Jaccard similarity for reordered names (e.g. "محمد احمد" vs "احمد محمد")
    val tokensA = a.split(" ").filter { it.length >= 2 }.toSet()
    val tokensB = b.split(" ").filter { it.length >= 2 }.toSet()
    val tokenSim = if (tokensA.isNotEmpty() && tokensB.isNotEmpty()) {
        val inter = tokensA.intersect(tokensB).size
        val union = tokensA.union(tokensB).size
        if (union > 0) inter.toDouble() / union.toDouble() else 0.0
    } else 0.0

    // Substring containment boost when shorter normalized name is meaningful (>= 4 chars)
    val minCompact = min(compactA.length, compactB.length)
    val containSim = if (minCompact >= 4 && (compactA.contains(compactB) || compactB.contains(compactA))) {
        val ratio = minCompact.toDouble() / max(compactA.length, compactB.length).toDouble()
        if (ratio >= 0.55) 0.78 else 0.0
    } else 0.0

    // Shared multi-word subset (e.g. "محمد علي حسن" vs "محمد علي")
    val subsetSim = if (tokensA.size >= 2 && tokensB.size >= 2) {
        val inter = tokensA.intersect(tokensB).size
        if (inter >= 2 && inter == min(tokensA.size, tokensB.size)) 0.80 else 0.0
    } else 0.0

    return maxOf(editSim, compactSim, tokenSim, containSim, subsetSim)
}

fun areCustomersLikelyDuplicates(a: Customer, b: Customer): Boolean {
    if (a.id.isNotBlank() && a.id == b.id) return false
    val normA = normalizeArabicCustomerName(a.name)
    val normB = normalizeArabicCustomerName(b.name)
    if (normA.isNotEmpty() && normA == normB) return true
    if (phonesMatch(a.phone, b.phone)) return true
    return customerNameSimilarity(a.name, b.name) >= 0.72
}

/**
 * Finds an existing customer whose normalized name matches [candidateName] exactly.
 * Also matches when [candidatePhone] has >= 7 digits and matches an existing customer phone.
 */
fun findExactDuplicateCustomer(
    candidateName: String,
    candidatePhone: String,
    existing: List<Customer>,
    excludeId: String = ""
): Customer? {
    val normName = normalizeArabicCustomerName(candidateName)
    if (normName.isNotEmpty()) {
        existing.firstOrNull { c ->
            c.id != excludeId && normalizeArabicCustomerName(c.name) == normName
        }?.let { return it }
    }
    if (normalizePhoneSuffix(candidatePhone).isNotEmpty()) {
        existing.firstOrNull { c ->
            c.id != excludeId && phonesMatch(c.phone, candidatePhone)
        }?.let { return it }
    }
    return null
}

/**
 * Finds an exact normalized-name duplicate (used for strict uniqueness checks on save).
 */
fun findExactNameDuplicate(
    candidateName: String,
    existing: List<Customer>,
    excludeId: String = ""
): Customer? {
    val normName = normalizeArabicCustomerName(candidateName)
    if (normName.isEmpty()) return null
    return existing.firstOrNull { c ->
        c.id != excludeId && normalizeArabicCustomerName(c.name) == normName
    }
}

/**
 * Finds similar (but not exact duplicate) customers for live warning hints.
 */
fun findSimilarCustomers(
    candidateName: String,
    candidatePhone: String,
    existing: List<Customer>,
    excludeId: String = "",
    maxResults: Int = 4
): List<Customer> {
    val normName = normalizeArabicCustomerName(candidateName)
    if (normName.length < 2 && normalizePhoneSuffix(candidatePhone).isEmpty()) return emptyList()

    val exactId = findExactDuplicateCustomer(candidateName, candidatePhone, existing, excludeId)?.id
    return existing
        .asSequence()
        .filter { it.id != excludeId && it.id != exactId }
        .mapNotNull { c ->
            val sim = if (normName.length >= 2) customerNameSimilarity(candidateName, c.name) else 0.0
            val samePhone = phonesMatch(c.phone, candidatePhone)
            if (samePhone || sim >= 0.72) c to (if (samePhone) 1.0 else sim) else null
        }
        .sortedByDescending { it.second }
        .take(maxResults)
        .map { it.first }
        .toList()
}

data class DuplicateCustomerGroup(
    val key: String,
    val members: List<Customer>,
    val suggestedPrimaryId: String,
    val reason: String
)

fun findDuplicateCustomerGroups(customers: List<Customer>): List<DuplicateCustomerGroup> {
    if (customers.size < 2) return emptyList()
    val n = customers.size
    val parent = IntArray(n) { it }

    fun find(x: Int): Int {
        var r = x
        while (parent[r] != r) r = parent[r]
        var curr = x
        while (parent[curr] != r) {
            val next = parent[curr]
            parent[curr] = r
            curr = next
        }
        return r
    }

    fun union(a: Int, b: Int) {
        val ra = find(a)
        val rb = find(b)
        if (ra != rb) parent[rb] = ra
    }

    for (i in 0 until n) {
        for (j in i + 1 until n) {
            if (areCustomersLikelyDuplicates(customers[i], customers[j])) {
                union(i, j)
            }
        }
    }

    val clusters = LinkedHashMap<Int, MutableList<Customer>>()
    for (i in 0 until n) {
        val root = find(i)
        clusters.getOrPut(root) { mutableListOf() }.add(customers[i])
    }

    return clusters.values
        .filter { it.size >= 2 }
        .map { members ->
            val sortedMembers = members.sortedWith(
                compareByDescending<Customer> { it.phone.isNotBlank() }
                    .thenByDescending { it.totalPurchases }
                    .thenByDescending { kotlin.math.abs(it.debtBalance) > 0.01 }
                    .thenBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
            )
            val suggested = sortedMembers.first()
            val normNames = members.map { normalizeArabicCustomerName(it.name) }.toSet()
            val hasPhoneMatch = members.any { a ->
                members.any { b -> a.id != b.id && phonesMatch(a.phone, b.phone) }
            }
            val reason = when {
                normNames.size == 1 -> "اسم مكرر متطابق"
                hasPhoneMatch -> "نفس رقم الهاتف"
                else -> "أسماء متشابهة"
            }
            val key = sortedMembers.map { it.id }.sorted().joinToString("|")
            DuplicateCustomerGroup(
                key = key,
                members = sortedMembers,
                suggestedPrimaryId = suggested.id,
                reason = reason
            )
        }
        .sortedByDescending { it.members.size }
}

/**
 * Combines [primary] with [duplicates], preserving primary identity/name, summing balances,
 * filling blank phone from duplicates, and concatenating unique notes (capped at 300 chars).
 */
fun buildMergedCustomer(primary: Customer, duplicates: List<Customer>): Customer {
    val others = duplicates.filter { it.id != primary.id }
    if (others.isEmpty()) return primary

    val combinedDebt = roundMoney(
        (primary.debtBalance + others.sumOf { it.debtBalance }).coerceIn(-100_000_000.0, 100_000_000.0)
    )
    val combinedPurchases = roundMoney(
        (primary.totalPurchases + others.sumOf { it.totalPurchases }).coerceIn(0.0, 100_000_000.0)
    )
    val mergedPhone = primary.phone.trim().ifBlank {
        others.firstOrNull { it.phone.isNotBlank() }?.phone?.trim().orEmpty()
    }.take(30)

    val uniqueNotes = LinkedHashSet<String>()
    primary.notes.trim().takeIf { it.isNotBlank() }?.let { uniqueNotes.add(it) }
    others.forEach { d ->
        d.notes.trim().takeIf { it.isNotBlank() }?.let { uniqueNotes.add(it) }
        if (normalizeArabicCustomerName(d.name) != normalizeArabicCustomerName(primary.name)) {
            uniqueNotes.add("مدمج مع: ${d.name.trim()}")
        }
    }
    val mergedNotes = uniqueNotes.joinToString(" | ").take(300)

    return primary.copy(
        name = primary.name.trim().take(80),
        phone = mergedPhone,
        customerType = CustomerType.fromRaw(primary.customerType).name,
        debtBalance = combinedDebt,
        totalPurchases = combinedPurchases,
        notes = mergedNotes
    )
}
