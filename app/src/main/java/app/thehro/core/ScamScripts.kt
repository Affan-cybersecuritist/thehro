package app.thehro.core

/** A known Indian phone-scam script: how it opens, how it really ends, and the one thing to do. */
data class ScamScript(val id: String, val name: String, val ending: String, val action: String)

/** Matches what a caller claims and asks for against the scripts scammers actually use. Deterministic: the same answers give the same result. */
object ScamScripts {
    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val arrest = r("digital ?arrest|arrest|warrant|cbi|narcotic|drugs?|money ?laundering|ed officer|enforcement directorate|crime branch|video ?call.{0,20}(?:police|officer)|गिरफ्तार|अरेस्ट|கைது|पुलिस|सीबीआई|वारंट|ड्रग्स|मनी लॉन्ड्रिंग|காவல்|போலீஸ்|வாரண்ட்|போதை")
    private val parcel = r("parcel|courier|fedex|dhl|blue ?dart|customs|package|shipment|पार्सल|கூரியர்|பார்சல்|कूरियर|कस्टम|पैकेज|சுங்க|பார்சல்")
    private val kyc = r("kyc|account.{0,15}(?:block|suspend|freez|close)|card.{0,10}block|pan.{0,10}(?:link|update)|aadhaar.{0,10}(?:link|update)|केवाईसी|खाता.{0,10}बंद|கணக்கு.{0,12}முடக்|बैंक|खाता.{0,12}(?:ब्लॉक|बंद)|कार्ड.{0,10}ब्लॉक|ओटीपी|வங்கி|ஓடிபி|கணக்கு")
    private val power = r("electricity|power ?cut|bijli|light.{0,10}(?:cut|disconnect)|meter|bill.{0,10}(?:pending|unpaid)|बिजली|மின்|बिजली|बिल.{0,10}बकाया|மின்சாரம்|மின் இணைப்பு|மின் கட்டணம்")
    private val buyer = r("olx|army|cantonment|crpf|buyer|advance.{0,10}(?:pay|amount)|scan.{0,10}(?:to|for).{0,10}receive|i will pay you|पेमेंट भेज|फौजी|आर्मी|खरीदार|ராணுவ|வாங்குபவர்")
    private val prize = r("lottery|prize|winner|won|kbc|lucky draw|cash ?back|refund|reward|इनाम|लॉटरी|பரிசு|इनाम|लॉटरी|कैशबैक|रिफंड|பரிசு|லாட்டரி|கேஷ்பேக்")
    private val job = r("part ?time|work from home|task|like.{0,10}(?:videos?|youtube)|rating|review.{0,10}(?:hotel|product)|telegram|investment|trading|stock tips|पार्ट टाइम|नौकरी|घर से काम|टास्क|निवेश|வேலை|வீட்டிலிருந்து|முதலீடு")
    private val sextortion = r("video.{0,30}(?:record|viral|leak)|(?:record|viral|leak).{0,30}video|nude|obscene|morph|expose|अश्लील|வீடியோ.{0,10}பரவ|अश्लील|वीडियो.{0,15}(?:वायरल|रिकॉर्ड)|ஆபாச|வீடியோ.{0,15}(?:வைரல்|பதிவு)")

    val all = listOf(
        ScamScript("digital-arrest", "Digital arrest", "They keep you on a video call for hours, say you are under arrest, and make you move your savings to a 'safe account' that is theirs.",
            "Hang up. Indian police never arrest anyone on a phone or video call, and never take money to close a case."),
        ScamScript("courier", "Courier or customs parcel", "A parcel 'with drugs in your name' is used to hand you to a fake police officer, then the digital-arrest script starts.",
            "Hang up. Courier companies don't transfer calls to the police. Check any parcel on the company's own website."),
        ScamScript("kyc", "Bank or KYC block", "They ask for an OTP or make you install an app, then empty your account while you think you are 'updating KYC'.",
            "Hang up and call the number printed on the back of your bank card. Banks never ask for an OTP or PIN on a call."),
        ScamScript("power", "Electricity cut-off", "They say your power will be cut tonight and ask you to pay a 'pending bill' or install an app.",
            "Hang up. Check your bill in your electricity board's own app or office. Boards don't call to collect money."),
        ScamScript("buyer", "Fake buyer (OLX, army officer)", "They send a QR or a collect request 'to pay you'. Scanning it and entering your PIN sends your money to them.",
            "You never need to scan a QR or enter your PIN to receive money. Ask them to pay to your UPI ID instead."),
        ScamScript("prize", "Prize, refund or cashback", "A small 'fee' or a QR to 'receive' your prize, then more fees until you stop paying.",
            "Real prizes and refunds never ask you to pay or scan anything. Hang up."),
        ScamScript("job", "Part-time job or investment task", "Small payouts at first to win trust, then bigger 'deposits' you can never withdraw.",
            "No real job asks you to pay to earn. Stop and don't send any deposit."),
        ScamScript("sextortion", "Video call blackmail", "A recorded or edited video and a demand to pay, then more demands after each payment.",
            "Don't pay: paying never ends it. Block them, keep the evidence and report on 1930 or cybercrime.gov.in."),
    )

    /** who: police, bank, family, company, stranger or blank; asks: asks-pay, safe, otp, app, stay-on; said: what the caller said, in any language. */
    fun match(who: String, asks: Set<String>, said: String): ScamScript? {
        val id = when {
            sextortion.containsMatchIn(said) -> "sextortion"
            parcel.containsMatchIn(said) -> "courier"
            who == "police" || arrest.containsMatchIn(said) || ("safe" in asks && "stay-on" in asks) -> "digital-arrest"
            power.containsMatchIn(said) -> "power"
            who == "bank" || kyc.containsMatchIn(said) || "otp" in asks -> "kyc"
            buyer.containsMatchIn(said) -> "buyer"
            job.containsMatchIn(said) -> "job"
            prize.containsMatchIn(said) -> "prize"
            "app" in asks -> "kyc"
            else -> null
        }
        return all.firstOrNull { it.id == id }
    }

    /** Names the script from the AI's plain-English reading, so a caller's words in any language can still be named. */
    fun fromAiReading(reason: String): ScamScript? = match("", emptySet(), reason)

    /** The two weapons every phone scam needs. Each answer here shows one of them in use. */
    fun hurrySigns(asks: Set<String>, said: String): Boolean =
        "stay-on" in asks || r("urgent|immediately|right now|today itself|within \\d+|last chance|don'?t (?:hang|cut|disconnect)|abhi|turant|तुरंत|अभी|जल्दी|உடனே|இப்போதே|அவசரம்").containsMatchIn(said)
    fun secrecySigns(asks: Set<String>, said: String): Boolean =
        "stay-on" in asks || r("don'?t tell|do not tell|keep (?:it )?(?:secret|confidential)|tell no ?one|nobody|alone|separate room|किसी को मत|किसी को न|गुप्त|யாரிடமும் சொல்லாத|ரகசியம்").containsMatchIn(said)
}
