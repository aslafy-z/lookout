#!/usr/bin/env bash
# The emulator of the workflows (Android 14 on a Pixel 6 unless EMULATOR_IMAGE and EMULATOR_DEVICE say another, no window), on a runner of GitHub.
#   dev/ci-emulator.sh start   installs its image and starts it in the background (emulator.log)
#   dev/ci-emulator.sh wait    waits until it has booted, then clears what could stand over the app
set -euo pipefail

export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
# avdmanager and the emulator look for the device here; without it the runner's own settings part them.
export ANDROID_AVD_HOME="$HOME/.android/avd"
# Not the smaller image for tests (atd): it draws nothing, and the lock is checked on the screen's pixels.
IMAGE="${EMULATOR_IMAGE:-system-images;android-34;google_apis;x86_64}"

case "${1:-}" in
  start)
    # The runner has KVM, closed to its user.
    sudo chmod 666 /dev/kvm
    mkdir -p "$ANDROID_AVD_HOME"
    # A download that ends early leaves nothing installed, and sdkmanager may still say it went well.
    for _ in 1 2 3; do
      yes | sdkmanager --install emulator "$IMAGE" > /dev/null || true
      if [ -x "$ANDROID_HOME/emulator/emulator" ] && [ -f "$ANDROID_HOME/${IMAGE//;//}/package.xml" ]; then break; fi
      sleep 10
    done
    echo no | avdmanager create avd --name test --package "$IMAGE" --device "${EMULATOR_DEVICE:-pixel_6}"
    # An image with the Play Store lets in only the key it finds as it starts.
    [ -f "$HOME/.android/adbkey" ] || adb keygen "$HOME/.android/adbkey"
    nohup "$ANDROID_HOME/emulator/emulator" -avd test -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -camera-back none > emulator.log 2>&1 &
    ;;
  wait)
    booted() { [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }
    for _ in $(seq 60); do if booted; then break; fi; sleep 5; done
    if ! booted; then tail -50 emulator.log; exit 1; fi
    for scale in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global "$scale" 0; done
    # Nothing may stand over the app: no sleeping screen, no lock, no word of the system on a slow process.
    adb shell svc power stayon true
    adb shell settings put global hide_error_dialogs 1
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
    adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
    adb shell dumpsys window | grep -E 'mCurrentFocus|mAwake|mDreamingLockscreen' || true
    ;;
  *)
    echo "usage: $0 start|wait" >&2
    exit 2
    ;;
esac
