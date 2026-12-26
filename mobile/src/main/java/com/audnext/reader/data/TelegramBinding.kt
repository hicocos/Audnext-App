package com.audnext.reader.data

private val bindingFormat = Regex("[2-9A-HJ-NP-Za-hj-np-z]{12}")

internal fun telegramBindingCode(raw: String): String {
    val compact = raw.filterNot { it == '-' || it.isWhitespace() }
    require(bindingFormat.matches(compact)) { "请输入机器人提供的 12 位 Telegram 绑定码" }
    return compact.uppercase()
}

// null means ordinary sign-in. Only the server can request a code for this account.
internal fun loginCodeAfterFailure(current: String?, failure: ApiFailure): String? =
    when {
        failure.status == 403 && failure.code == "TELEGRAM_BINDING_REQUIRED" -> ""
        failure.code == "TELEGRAM_ALREADY_BOUND" || failure.status == 401 -> null
        failure.code == "TELEGRAM_PROOF_INVALID" -> current?.let { "" }
        else -> current
    }
