package com.nayoncodex.orbitunnel

/**
 * Payload template parser/validator + preview (config only).
 * The template is NEVER sent by OrbiTunnel; this exists so users can
 * check/expand a template they own before using it elsewhere.
 * Supported tokens: [crlf] [lf] [cr] [host] [port] [host_port] [protocol] [ua]
 */
object Payload {
    val TOKENS = listOf("[crlf]", "[lf]", "[cr]", "[host]", "[port]", "[host_port]", "[protocol]", "[ua]")

    data class Result(val ok: Boolean, val message: String, val preview: String)

    fun validate(template: String): String? {
        if (template.isBlank()) return "Payload খালি"
        if (template.length > 4096) return "Payload অনেক বড় (সর্বোচ্চ 4096 অক্ষর)"
        val unknown = Regex("\\[[a-zA-Z0-9_]+]").findAll(template)
            .map { it.value.lowercase() }.filter { it !in TOKENS }.toList()
        if (unknown.isNotEmpty()) return "অজানা টোকেন: ${unknown.distinct().joinToString(", ")}"
        if (template.contains('\u0000')) return "Payload-এ অবৈধ অক্ষর আছে"
        return null
    }

    /** Expands tokens for preview. CRLF shown as real line breaks. */
    fun expand(template: String, host: String, port: Int, protocol: String): String =
        template
            .replace("[crlf]", "\r\n", ignoreCase = true)
            .replace("[lf]", "\n", ignoreCase = true)
            .replace("[cr]", "\r", ignoreCase = true)
            .replace("[host_port]", "$host:$port", ignoreCase = true)
            .replace("[host]", host, ignoreCase = true)
            .replace("[port]", port.toString(), ignoreCase = true)
            .replace("[protocol]", protocol, ignoreCase = true)
            .replace("[ua]", "OrbiTunnel/1.2.0", ignoreCase = true)

    fun preview(template: String, host: String, port: Int, protocol: String): Result {
        val error = validate(template)
        if (error != null) return Result(false, error, "")
        val expanded = expand(template, host, port, protocol)
        // Make control characters visible in the preview.
        val visible = expanded.replace("\r", "\\r").replace("\n", "\\n\n")
        return Result(true, "ঠিক আছে — ${expanded.length} বাইট (শুধু প্রিভিউ, পাঠানো হয় না)", visible)
    }
}
