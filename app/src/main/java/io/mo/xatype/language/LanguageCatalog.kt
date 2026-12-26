package io.mo.xatype.language

import io.mo.xatype.keyboard.KeyboardChoice

internal object LanguageCatalog {
    private const val REVISION = "83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb"
    private const val PATH = "/src/data/dictionary_oss/"
    val japanese = LanguagePack(
        "日本語", KeyboardChoice.JAPANESE, 72_664_294,
        "e90b00a4efd3c4c10fb3c81ae7074300167aee4decce8aa3f77dcf5732702b5c",
        mapOf(
            "connection_single_column.txt" to "07aa59453223ecbff74739b5219da7bfdc6a3691a6f8a13a56fc2d4d509432c5",
            "dictionary00.txt" to "5b81c3daccdb4cd61606d61f136ed1f553df64ffde3f3ebcb586e389fb298f83",
            "dictionary01.txt" to "1cc98c17fb138adacfa380074519923b3509fa6b153eb2bb71ca0889e090c80a",
            "dictionary02.txt" to "5541d559213a80dfd63c81b1e6976f20d5321342103cdb1e3b8aeb727fb4f99f",
            "dictionary03.txt" to "2f40116c3fc09edea0989f2856f556a34d25f1cc239b56e7243e175c30290a8f",
            "dictionary04.txt" to "1b08889c527afc3dad403f89452d1fc60187fed8131eb1101ffadb0ecb82bc9a",
            "dictionary05.txt" to "614b4b8246173e68d80bfaae897dfb4990eac3ee9c8bb2eedc3c1f2a3d681d00",
            "dictionary06.txt" to "f22dd6184e46e49ec302b42746626af3d4e0ecd269b3b96316e57343af777c34",
            "dictionary07.txt" to "d05ecfb3d4e4ae721637dba56ff63057255ebb8e350b0e2996796df9323a5755",
            "dictionary08.txt" to "b5446c22b68efed2f8b070abd8b127d352a74c21398e59ab40dbf5b4f8ae8906",
            "dictionary09.txt" to "1258bf824c44186917a6501884f336b7c04aad1983e7d7e60573800ef39aa886"
        ),
        listOf("https://raw.githubusercontent.com/google/mozc/$REVISION${PATH}{name}",
            "https://api.github.com/repos/google/mozc/contents${PATH}{name}?ref=$REVISION",
            "https://cdn.jsdelivr.net/gh/google/mozc@$REVISION${PATH}{name}"),
        JapaneseDictionary.Companion::compile, validate = JapaneseDictionary.Companion::validate
    ) { file ->
        val dictionary = JapaneseDictionary.open(file)
        return@LanguagePack {
            val decoder = dictionary.Decoder()
            JapaneseEngine(decoder::reset, decoder::convert)
        }
    }
    val all = listOf(japanese)
}
