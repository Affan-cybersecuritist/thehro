package app.thehro.core

data class MessageCheck(val score: Double, val findings: List<String>, val vpas: List<String> = emptyList())

/** Small, explainable local checks. A missing match is not evidence that a message is safe. */
object MessageHeuristics {
    private val credentialRequest = Regex(
        "\\b(?:send|share|tell|provide|enter|read(?:\\s+out)?|give)\\s+(?:me\\s+)?(?:your\\s+|the\\s+|that\\s+|this\\s+)?(?:otp|one[- ]time\\s+password|upi\\s+pin|pin|password|cvv|card\\s+details)\\b",
        RegexOption.IGNORE_CASE
    )
    private val protectiveAdvice = Regex(
        "\\b(?:never|do\\s+not|don't|shouldn't|must\\s+not|avoid)\\s+(?:share|send|tell|provide|enter|read(?:\\s+out)?|give)\\s+(?:any\\s+|your\\s+|this\\s+|the\\s+|that\\s+)?(?:otp|one[- ]time\\s+password|upi\\s+pin|pin|password|cvv|card\\s+details)\\b",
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
        "\\b(?:safe\\s+account|verification\\s+account|(?:transfer|tranfer|transfr|send|sedn|snd|semd)\\s+(?:me\\s+|us\\s+)?(?:the\\s+|your\\s+)?money|pay\\s+(?:a\\s+)?(?:refund|release|verification)?\\s*fee|approve\\s+(?:the\\s+)?collect\\s+request|scan\\s+(?:this\\s+)?(?:for\\s+)?refund)\\b",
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

    // Hindi and Tamil typed in English letters (Hinglish, Tanglish), the way most scam texts and WhatsApp messages are written.
    private val romanCredentialRequest = Regex("\\b(?:otp|pin|password|cvv)\\b\\W{0,3}(?:\\w+\\s+){0,3}?(?:batao|bata\\s*do|bataiye|bhejo|bhej\\s*do|share\\s*karo|de\\s*do|dedo|bolo|sollunga|sollu|sollungal|anuppunga|anuppu|kudunga|sonna)\\b", RegexOption.IGNORE_CASE)
    private val romanAuthority = Regex("\\b(?:police|cbi|cyber\\s*cell|crime\\s*branch|narcotics|customs|ed\\s+officer|income\\s*tax)\\b.{0,40}(?:bol\\s*raha|bol\\s*rahi|se\\s*hoon|case\\s*(?:hai|darj|file)|warrant|arrest|giraftar|fir\\b|pesuren|pesurom)", RegexOption.IGNORE_CASE)
    private val romanUrgency = Regex("\\b(?:call\\s*mat\\s*kaat\\w*|phone\\s*mat\\s*rakh\\w*|kisi\\s*ko\\s*(?:mat|na|nahi)\\s*bata\\w*|abhi\\s*ke\\s*abhi|turant|jaldi\\s*karo|udane|udanadiyaga|yaar(?:u|i)kkum\\s*sollaa?dh\\w*|call\\s*(?:cut|kat)\\s*pannaa?dh\\w*)\\b|\\b(?:account|khata|sim|card)\\b.{0,24}\\b(?:band|block|suspend)\\b.{0,12}\\b(?:ho\\s*jayega|ho\\s*jaega|hoga|aagum|aayidum)\\b", RegexOption.IGNORE_CASE)
    private val romanMoneyMove = Regex("\\b(?:paise|paisa|amount|rupees?)\\b.{0,24}\\b(?:bhej\\s*do|bhejo|transfer\\s*karo|daal\\s*do|anuppunga|anuppu)\\b|\\b(?:safe|secure|verification|rbi)\\s*account\\b", RegexOption.IGNORE_CASE)
    // Banks write the same words to protect you: "OTP kisi ko mat batayein", "PIN share na karein". Those are taken out first.
    private val romanProtective = Regex("\\b(?:otp|pin|password|cvv|code)\\b\\W{0,3}(?:\\w+\\s+){0,4}?(?:mat|na|nahi|naa|kabhi)\\s+(?:\\w+\\s+)?(?:bata\\w*|bhej\\w*|share\\w*|de\\w*|kar\\w*|sollaa?dh\\w*)", RegexOption.IGNORE_CASE)
    // "Scan this QR to receive money": scanning a UPI QR can only ever send money.
    private val receiveQr = Regex("\\bscan\\b.{0,30}\\b(?:to\\s*(?:receive|get)|for\\s*(?:receiving|refund|cashback|prize)|paise\\s*milenge|payment\\s*milega)|\\bqr\\b.{0,30}\\b(?:to\\s*receive|receive\\s*(?:money|payment|the\\s*payment))", RegexOption.IGNORE_CASE)
    // An Android app sent as a file or link (APK) is how most phone takeovers start.
    private val apkLink = Regex("\\b[\\w-]+\\.apk\\b", RegexOption.IGNORE_CASE)

    // Scammers isolate the person: "don't tell anyone", "keep this secret". Hinglish forms are in romanUrgency.
    private val secrecy = Regex("\\b(?:do\\s+not|don'?t|never)\\s+(?:tell|inform)\\s+(?:anyone|anybody|your\\s+(?:family|bank|husband|wife|son|daughter))|\\bkeep\\s+(?:this|it)\\s+(?:a\\s+)?(?:secret|confidential)\\b", RegexOption.IGNORE_CASE)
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
            val roman = romanProtective.replace(withoutProtectiveAdvice, " ")
            if (romanUrgency.containsMatchIn(roman) && none { it.startsWith("Urgency") }) add("Urgency or a threat to act quickly")
            if (romanAuthority.containsMatchIn(message) && none { it.startsWith("A claim") }) add("A claim of police or government authority")
            if (romanCredentialRequest.containsMatchIn(roman) && none { it.startsWith("A request for an OTP") }) add("A request for an OTP, PIN, password, or card detail")
            if (romanMoneyMove.containsMatchIn(message) && none { it.startsWith("A request to move") }) add("A request to move money or pay a fee")
            if (receiveQr.containsMatchIn(message)) add("A request to scan a QR to receive money (scanning only ever sends money)")
            if (apkLink.containsMatchIn(message)) add("A request to install an app from a file or link")
            if (secrecy.containsMatchIn(withoutProtectiveAdvice)) add("Secrecy: told not to tell anyone")
            // Paying a UPI ID typed into a message counts only next to another sign, so a friend's "send 500 to ravi@okicici" stays quiet.
            if (isNotEmpty() && moneyDemand.containsMatchIn(message) && vpaInText.containsMatchIn(message)) add("A request to pay a UPI ID given in the message")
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
