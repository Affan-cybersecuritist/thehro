package app.thehro.core

data class MessageCheck(val score: Double, val findings: List<String>, val vpas: List<String> = emptyList())

/** Small, explainable local checks. A missing match is not evidence that a message is safe. */
object MessageHeuristics {
    private val credentialRequest = Regex(
        "\\b(?:send|share|tell|provide|enter|read(?:\\s+out)?|give)\\s+(?:me\\s+)?(?:your\\s+|the\\s+|that\\s+|this\\s+)?(?:otp|one[- ]time\\s+password|upi\\s+pin|pin|password|cvv|card\\s+details)\\b",
        RegexOption.IGNORE_CASE
    )
    private val protectiveAdvice = Regex(
        "\\b(?:never|do\\s+not|don't|shouldn't|must\\s+not|avoid)\\s+(?:share|send|tell|provide|enter|read(?:\\s+out)?|give)\\s+(?:any\\s+|your\\s+)?(?:otp|one[- ]time\\s+password|upi\\s+pin|pin|password|cvv|card\\s+details)\\b",
        RegexOption.IGNORE_CASE
    )
    private val urgency = Regex(
        "\\b(?:urgent(?:ly)?|immediately|right\\s+now|act\\s+now|last\\s+warning|within\\s+\\d+\\s+(?:minutes?|hours?)|account\\s+(?:will\\s+be|is)\\s+(?:blocked|suspended)|do\\s+not\\s+disconnect|don't\\s+disconnect)\\b",
        RegexOption.IGNORE_CASE
    )
    private val authorityThreat = Regex(
        "\\b(?:digital\\s+arrest|arrest\\s+warrant|police\\s+(?:case|will\\s+arrest)|cbi\\s+(?:case|officer)|rbi\\s+(?:officer|notice))\\b",
        RegexOption.IGNORE_CASE
    )
    private val remoteAccess = Regex(
        "\\b(?:install\\s+(?:anydesk|teamviewer|quick\\s*support)|(?:share|show)\\s+(?:your\\s+)?screen|screen\\s*share|remote\\s+access)\\b",
        RegexOption.IGNORE_CASE
    )
    private val moneyMove = Regex(
        "\\b(?:safe\\s+account|verification\\s+account|(?:transfer|send)\\s+(?:me\\s+|us\\s+)?(?:the\\s+|your\\s+)?money|pay\\s+(?:a\\s+)?(?:refund|release|verification)?\\s*fee|approve\\s+(?:the\\s+)?collect\\s+request|scan\\s+(?:this\\s+)?(?:for\\s+)?refund)\\b",
        RegexOption.IGNORE_CASE
    )
    // Extortion: a threat to expose or leak, together with a money demand ("send 10k or I will expose you").
    private val exposeThreat = Regex("\\b(?:expose|leak|viral|morph|blackmail)|(?:photos?|videos?|pics?|chats?).{0,20}(?:family|friends|contacts|everyone)", RegexOption.IGNORE_CASE)
    private val moneyDemand = Regex("\\b(?:send|pay|transfer|give|bhej\\w*|de\\s*do)\\b.{0,24}(?:\\d+\\s*k\\b|\\d{3,}|rs\\.?|₹|money|paise|paisa|amount)|(?:\\d+\\s*k\\b|\\d{3,}|₹|rs\\.?)\\s*(?:send|pay|transfer|bhej\\w*|de\\s*do)", RegexOption.IGNORE_CASE)
    private val localLanguageUrgency = Regex("अभी तुरंत|तुरंत कार्रवाई|तुरन्त|खाता.{0,12}(?:बंद|ब्लॉक)|कॉल मत काटो|உடனடியாக|உடனே|கணக்கு.{0,14}(?:முடக்க|நிறுத்த)|அழைப்பைத்? துண்டிக்காதீர்கள்", RegexOption.IGNORE_CASE)
    private val localLanguageAuthority = Regex("डिजिटल अरेस्ट|गिरफ्तारी वारंट|पुलिस केस|सीबीआई अधिकारी|டிஜிட்டல் கைது|கைது வாரண்ட்|காவல்துறை.{0,16}(?:வழக்கு|அதிகாரி)", RegexOption.IGNORE_CASE)
    private val localLanguageCredentialRequest = Regex("(?:ओटीपी|otp|पिन|पासवर्ड|cvv).{0,32}(?:भेज|बत|साझा|दर्ज|बोल)|(?:भेज|बत|साझा|दर्ज|बोल).{0,32}(?:ओटीपी|otp|पिन|पासवर्ड|cvv)|(?:otp|pin|password).{0,32}(?:அனுப்பு|சொல்லு|சொல்லி|பகிர்|உள்ளிட)|(?:அனுப்பு|சொல்லு|சொல்லி|பகிர்|உள்ளிட).{0,32}(?:otp|pin|password)", RegexOption.IGNORE_CASE)
    private val localLanguageRemoteAccess = Regex("स्क्रीन शेयर|स्क्रीन साझा|रिमोट एक्सेस|anydesk|டீம் வியூவர்|திரையைப்? பகிர|தொலைநிலை அணுகல்", RegexOption.IGNORE_CASE)
    private val localLanguageMoneyMove = Regex("पैसे.{0,16}(?:भेज|ट्रांसफर)|सुरक्षित खाते|वेरिफिकेशन खाते|பணம்.{0,16}(?:அனுப்பு|மாற்று)|பாதுகாப்பான கணக்கு|சரிபார்ப்பு கணக்கு", RegexOption.IGNORE_CASE)

    // A UPI ID, not an email: the handle after @ has no dot.
    private val vpaInText = Regex("[a-z0-9._-]{2,}@[a-z][a-z0-9]{1,30}(?![.\\w])", RegexOption.IGNORE_CASE)

    fun analyze(message: String, model: ScamTextModel? = null): MessageCheck {
        if (message.isBlank()) return MessageCheck(0.0, emptyList())
        val withoutProtectiveAdvice = protectiveAdvice.replace(message, " ")
        val findings = buildList {
            if (urgency.containsMatchIn(withoutProtectiveAdvice)) add("Urgency or a threat to act quickly")
            if (authorityThreat.containsMatchIn(withoutProtectiveAdvice)) add("A claim of police or government authority")
            if (credentialRequest.containsMatchIn(withoutProtectiveAdvice)) add("A request for an OTP, PIN, password, or card detail")
            if (remoteAccess.containsMatchIn(withoutProtectiveAdvice)) add("A request for remote access or screen sharing")
            if (moneyMove.containsMatchIn(withoutProtectiveAdvice)) add("A request to move money or pay a fee")
            if (exposeThreat.containsMatchIn(message) && moneyDemand.containsMatchIn(message)) add("A request to pay under a threat (blackmail)")
            if (localLanguageUrgency.containsMatchIn(message) && none { it.startsWith("Urgency") }) add("Urgency or a threat to act quickly")
            if (localLanguageAuthority.containsMatchIn(message) && none { it.startsWith("A claim") }) add("A claim of police or government authority")
            if (localLanguageCredentialRequest.containsMatchIn(message) && none { it.startsWith("A request for an OTP") }) add("A request for an OTP, PIN, password, or card detail")
            if (localLanguageRemoteAccess.containsMatchIn(message) && none { it.startsWith("A request for remote") }) add("A request for remote access or screen sharing")
            if (localLanguageMoneyMove.containsMatchIn(message) && none { it.startsWith("A request to move") }) add("A request to move money or pay a fee")
        }
        // The trained model is a second opinion: alone it can raise an alert only when it is very sure.
        val modelProbability = model?.probability(message) ?: 0.0
        val withModel = if (modelProbability >= .7) findings + "Wording closely matches known scam messages" else findings
        val ruleScore = when {
            findings.any { it.startsWith("A request for") || it.startsWith("A request to") } && findings.size >= 2 -> .95
            findings.any { it.startsWith("A request for") || it.startsWith("A request to") || it.startsWith("A request for remote") } -> .8
            findings.size >= 2 -> .7
            findings.isNotEmpty() -> .35
            else -> 0.0
        }
        val score = when {
            withModel.size > findings.size && findings.isNotEmpty() -> maxOf(ruleScore, .7)
            modelProbability >= .9 -> maxOf(ruleScore, .7)
            withModel.size > findings.size -> maxOf(ruleScore, .35)
            else -> ruleScore
        }
        return MessageCheck(score, withModel, vpaInText.findAll(message).map { it.value.lowercase() }.distinct().take(5).toList())
    }
}
