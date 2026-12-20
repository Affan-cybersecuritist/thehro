#!/bin/sh
# End-to-end check on an Android emulator: a real (emulated) phone call from an unsaved number, hang-up,
# an SMS from that same number carrying a UPI ID, then a UPI payment to that ID. Thehro must hold it and say why.
set -u
APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
OUT="${2:-e2e-out}"
mkdir -p "$OUT"
PKG=app.thehro
CALLER=9876543210
fail=0
log() { printf '%s\n' "$*"; }
check() { if grep -q "$2" "$OUT/ui.txt"; then log "PASS: $1"; else log "FAIL: $1 (looked for: $2)"; fail=1; fi; }
# Taps the first on-screen element whose text is exactly $1.
# With a second argument N it taps the Nth match instead; "last" taps the bottom bar's label, which comes after the page's.
tap_text() {
  label="$1"; nth="${2:-1}"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  B=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "text=\"$label\"" | { if [ "$nth" = last ]; then tail -1; else sed -n "${nth}p"; fi; } | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | grep -o '[0-9]*' | tr '\n' ' ')
  set -- $B
  if [ $# -lt 4 ]; then log "could not find on screen: $label"; return 1; fi
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 3
}
dump_text() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -o 'text="[^"]*"' >> "$OUT/ui.txt"; }

adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
adb install -r -g "$APK" || exit 1
for p in READ_PHONE_STATE READ_CONTACTS RECEIVE_SMS POST_NOTIFICATIONS READ_CALL_LOG; do adb shell pm grant $PKG android.permission.$p 2>/dev/null; done
# What a user turns on in Settings > "Step in when a UPI app opens during a risky call".
adb shell appops set $PKG GET_USAGE_STATS allow
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener $PKG/$PKG.messages.ThehroMessageListenerService
adb shell cmd role add-role-holder android.app.role.CALL_SCREENING $PKG 0
adb shell cmd role get-role-holders android.app.role.CALL_SCREENING
# Skip the welcome pages: a returning user named Kamala.
adb shell "run-as $PKG mkdir -p shared_prefs"
printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"complete\" value=\"true\" /><boolean name=\"tour_done\" value=\"true\" /><string name=\"user_name\">Kamala</string></map>" > "$OUT/intro.xml"
adb push "$OUT/intro.xml" /data/local/tmp/intro.xml
adb shell "run-as $PKG cp /data/local/tmp/intro.xml shared_prefs/thehro_intro.xml"
adb shell am start -n $PKG/.MainActivity
sleep 8
adb shell input keyevent KEYCODE_HOME

log "== Incoming call from an unsaved number, answered, then hung up"
adb emu gsm call $CALLER
sleep 6
adb emu gsm accept $CALLER
sleep 75
adb emu gsm cancel $CALLER
sleep 5
adb shell "run-as $PKG cat shared_prefs/call_context.xml" | tee "$OUT/call_context.xml"

log "== The same number sends an SMS with a UPI ID"
adb emu sms send $CALLER "Sir this is SBI. Your account will be blocked today. Pay the verification fee urgently to sbi.verify@ybl"
sleep 8
adb shell "run-as $PKG cat shared_prefs/thehro_message_signal.xml" | tee "$OUT/message_signal.xml"

log "== The user pays that UPI ID"
adb shell am start -a android.intent.action.VIEW -d "'upi://pay?pa=sbi.verify@ybl&pn=SBI%20Verification&am=2000'" $PKG
sleep 12
# The amount field may open the keyboard; close it so swipes scroll the page, not the keyboard.
if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent KEYCODE_BACK; sleep 2; fi
SIZE=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${SIZE%x*}; H=${SIZE#*x}
X=$((W / 2)); FROM=$((H * 70 / 100)); TO=$((H * 25 / 100))
: > "$OUT/ui.txt"
for i in 1 2 3 4 5 6 7 8; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -o 'text="[^"]*"' >> "$OUT/ui.txt"
  adb exec-out screencap -p > "$OUT/screen-$i.png"
  adb shell input swipe $X $FROM $X $TO 500
  sleep 2
done
cat "$OUT/ui.txt"
check "the payment is held" "Hold risky payment"
check "the call that just ended counts after hang-up" "called you"
check "the SMS from the caller is linked to the payment" "came from the number that called you"
check "the UPI ID from the scam SMS is flagged" "sent to you in a message that looks like a scam"

log "== Right after the unknown call, the user opens a UPI app (this emulator build treats Settings as one)"
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell am start -a android.settings.SETTINGS
sleep 6
: > "$OUT/ui.txt"
dump_text
adb exec-out screencap -p > "$OUT/upi-pause.png"
adb shell input swipe $X $FROM $X $TO 500; sleep 2
dump_text
cat "$OUT/ui.txt"
check "Thehro steps in front of the UPI app after the unknown call" "An unknown number just called you"
check "the pause screen offers to check the call" "Is this a scam? Check the call"
tap_text "I know this caller, continue to Test UPI app"
adb shell input keyevent KEYCODE_HOME; sleep 2

log "== Home shows the call and everything linked to it as one story"
adb shell am start -n $PKG/.MainActivity
sleep 5
tap_text "Home" last
: > "$OUT/ui.txt"
dump_text
adb shell input swipe $X $FROM $X $TO 500; sleep 2
dump_text
adb exec-out screencap -p > "$OUT/home-story.png"
cat "$OUT/ui.txt"
check "Home shows the call story" "This call so far"
check "the call story says the risk is high" "High risk: this looks like a scam call"
adb shell input keyevent KEYCODE_HOME; sleep 2

log "== The user makes an outgoing call, then opens Activity > Calls"
adb shell am start -a android.intent.action.CALL -d tel:1234567890
sleep 10
adb shell input keyevent KEYCODE_ENDCALL
sleep 6
adb shell am start -n $PKG/.MainActivity
sleep 5
: > "$OUT/ui.txt"
tap_text "Activity" && tap_text "Calls"
dump_text
adb exec-out screencap -p > "$OUT/calls.png"
for i in 1 2 3; do adb shell input swipe $X $FROM $X $TO 500; sleep 2; dump_text; done
cat "$OUT/ui.txt"
check "the incoming call is in the Calls screen" "9876543210"
check "the outgoing call is in the Calls screen" "Outgoing call"
check "the call story links the caller's SMS to the call" "Message from the same number"
check "the call story links the payment link to the call" "Payment link opened"
check "the call story links the UPI app to the call" "Test UPI app opened"
: > "$OUT/ui.txt"
tap_text "Activity" last && tap_text "Messages"
dump_text
# The inbox sits under the "check a message yourself" box, so scroll once and read again.
for i in 1 2; do adb shell input swipe $X $FROM $X $TO 500; sleep 2; dump_text; done
adb exec-out screencap -p > "$OUT/messages.png"
cat "$OUT/ui.txt"
check "the scam SMS is in the Messages screen" "sbi.verify@ybl"
# Deck screenshots (screens branch only): a live call, a payment to a "CBI safe account", the hold, Home during the call.
if [ "${PRINT_SHOTS:-}" = 1 ]; then
  log "== Extra screens for the pitch deck"
  adb shell dumpsys deviceidle whitelist +$PKG >/dev/null 2>&1
  adb emu gsm call 9123456780; sleep 4; adb emu gsm accept 9123456780; sleep 25
  adb shell am start -a android.intent.action.VIEW -d "'upi://pay?pa=cbi.safe.acct@ybl&pn=CBI%20Safe%20Account&am=48000'" $PKG
  sleep 12
  if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent KEYCODE_BACK; sleep 2; fi
  adb exec-out screencap -p > "$OUT/deck-review-1.png"
  adb shell input swipe $X $FROM $X $TO 500; sleep 2
  adb exec-out screencap -p > "$OUT/deck-review-2.png"
  for i in 1 2 3 4 5 6 7 8; do
    if tap_text "Hold risky payment"; then break; fi
    adb shell input swipe $X $FROM $X $TO 500; sleep 2
  done
  sleep 5
  adb exec-out screencap -p > "$OUT/deck-hold-1.png"
  adb shell input swipe $X $FROM $X $TO 500; sleep 2
  adb exec-out screencap -p > "$OUT/deck-hold-2.png"
  adb shell input swipe $X $FROM $X $TO 500; sleep 2
  adb exec-out screencap -p > "$OUT/deck-hold-3.png"
  adb emu gsm cancel 9123456780; sleep 8
  adb exec-out screencap -p > "$OUT/deck-hold-after.png"
  for f in upi-pause home-story calls messages screen-1 screen-2 screen-3 deck-review-1 deck-review-2 deck-hold-1 deck-hold-2 deck-hold-3 deck-hold-after; do
    [ -f "$OUT/$f.png" ] || continue
    echo "=====SHOT $f"
    base64 -w 3000 "$OUT/$f.png"
    echo "=====END $f"
  done
fi
exit $fail
