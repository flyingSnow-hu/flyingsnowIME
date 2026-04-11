package com.example.pinyinime

object LatinKanaSuggestionEngine {

    private val englishWords: List<String> = listOf(
        "hello", "world", "good", "great", "game", "input", "keyboard", "candidate",
        "android", "phone", "message", "today", "tomorrow", "night", "morning", "afternoon",
        "coffee", "water", "music", "movie", "travel", "train", "station", "school", "office",
        "project", "feature", "commit", "branch", "release", "version", "debug", "build",
        "simple", "quick", "smart", "sample", "support", "system", "service", "screen",
        "language", "english", "japanese", "chinese", "roman", "romaji", "typing", "predict",
        "please", "thanks", "sorry", "awesome", "amazing", "beautiful", "normal", "design",
        "table", "popup", "window", "button", "space", "enter", "delete", "update",
        "future", "final", "open", "close", "start", "stop", "select", "cancel", "confirm"
    ).distinct().sorted()

    private val japaneseByRomaji: List<Pair<String, String>> = listOf(
        "konnichiha" to "こんにちは",
        "ohayou" to "おはよう",
        "konbanha" to "こんばんは",
        "arigatou" to "ありがとう",
        "sumimasen" to "すみません",
        "gomen" to "ごめん",
        "watashi" to "わたし",
        "anata" to "あなた",
        "nihon" to "にほん",
        "tokyo" to "とうきょう",
        "osaka" to "おおさか",
        "sushi" to "すし",
        "ramen" to "らーめん",
        "neko" to "ねこ",
        "inu" to "いぬ",
        "yama" to "やま",
        "kawa" to "かわ",
        "mizu" to "みず",
        "densha" to "でんしゃ",
        "eki" to "えき",
        "gakkou" to "がっこう",
        "kaisha" to "かいしゃ",
        "sensei" to "せんせい",
        "nihongo" to "にほんご",
        "eigo" to "えいご"
    )

    fun englishCandidates(prefix: String, limit: Int = 120): List<Candidate> {
        val p = prefix.lowercase()
        if (p.isBlank()) return emptyList()
        return englishWords
            .asSequence()
            .filter { it.startsWith(p) }
            .take(limit)
            .mapIndexed { idx, word -> Candidate(word = word, freq = idx + 1, syllablesConsumed = 1) }
            .toList()
    }

    fun japaneseCandidates(romajiPrefix: String, limit: Int = 120): List<Candidate> {
        val p = romajiPrefix.lowercase()
        if (p.isBlank()) return emptyList()
        return japaneseByRomaji
            .asSequence()
            .filter { it.first.startsWith(p) }
            .take(limit)
            .mapIndexed { idx, pair -> Candidate(word = pair.second, freq = idx + 1, syllablesConsumed = 1) }
            .toList()
    }
}
