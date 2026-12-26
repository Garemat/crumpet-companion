package io.github.garemat.crumpet.assist

/** Apps and sites whose screens never leave the phone. Matching is by name, so it can miss one;
 *  most banking and password apps also refuse screenshots themselves. */
object ScreenPolicy {
    private val PARTS = listOf(
        "bank", "monzo", "starling", "revolut", "barclay", "hsbc", "lloyds", "natwest", "santander",
        "nationwide", "halifax", "tsb", "firstdirect", "rbs", "chase", "amex", "americanexpress",
        "paypal", "klarna", "wise", "transferwise", "coinbase", "kraken", "binance", "trading212",
        "vanguard", "hargreaves", "wallet", "walletnfcrel", "bitwarden", "vaultwarden", "onepassword", "1password",
        "agilebits", "lastpass", "dashlane", "keepass", "keepassdroid", "protonpass", "authenticator",
        "authy", "aegis", "nhs", "nhsapp",
        // Apps whose package doesn't carry their name: Monzo, Lloyds/Halifax/Bank of Scotland, Curve, 2FAS, Keeper, Cash App
        "getmondo", "grppl", "imaginecurve", "twofasapp", "callpod", "squareup",
        "virginmoney", "nutmeg", "enpass", "nordpass",
    )
    private val CONTAINS = PARTS.filter { it.length >= 6 || it == "bank" || it == "monzo" || it == "aegis" }

    fun isBlocked(source: String): Boolean {
        val s = source.lowercase()
        if (s.startsWith("proton.android.pass") || s == "pass.proton.me" || s.startsWith("io.ente.auth")) return true
        return s.split('.', '_', '-').any { it in PARTS } || CONTAINS.any { it in s }
    }
}
