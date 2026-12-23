# Data safety answers

For Hox (`com.oddbitlab.hox`), including its input method. Quoted definitions are from [Play’s Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469).

The app has no Send feedback screen and posts nothing to a server of the publisher’s. The only text about the phone that leaves it is a problem report the person shares themselves.

| Play declaration | Answer |
| --- | --- |
| Does the app collect or share any of the required user data types? | **No.** |
| Is all of the user data collected by your app encrypted in transit? | Not asked when nothing is collected. The app allows HTTPS only (`usesCleartextTraffic="false"`). |
| Do you provide a way for users to request that their data is deleted? | Not asked when nothing is collected. |
| Account creation or account deletion URL | **No account creation.** |
| Independent security review or certification | **No claim.** |

## Data types

None. “"Collect" means transmitting data from your app off a user’s device.” Audio, typed text, transcripts, clipboard, vocabulary, corrections, photos and the problem log stay on the phone.

**Problem report:** Report a problem (About and help) shows the log; the person can share it through Android’s share sheet to an app and recipient they choose, or copy it. Nothing is sent without that action. It falls under Play’s exemption for a “user-initiated action, where the user reasonably expects the data to be shared”.

## Network

The same list as [the privacy policy](policy/privacy-policy.txt). Every request shows the server the phone’s IP address; none carries anything typed or said.

- Update check: when the app is opened, at most once a day and never on a metered network, or when the person taps Check. Reads `update.json` and its signature from oddbitlab.com, or from github.com if that fails. The request carries the app version.
- App update download, on the person’s tap: from oddbitlab.com, github.com (and its download hosts) or huggingface.co.
- Speech model downloads, during setup or on the person’s tap: from huggingface.co and its delivery hosts, with a fixed Hox user agent (Mox’s carries the app version).
- A model link the person pastes: whatever https address they gave.

The microphone is used only while the person dictates. Audio is processed in memory and never saved. Inserting text into another app gives it the text; that app’s handling of it is separate.

## Before submitting

- The release build sets `UPDATES` to true, so the Play build still contains Hox’s own update check and installer. Play does not allow an app from Play to update itself outside Play: settle that first, then recheck the Network list.
- **Privacy policy URL:** none published yet. The live page must say the same as [the Android policy](policy/privacy-policy.txt), shown in the app under Settings › Privacy › Privacy policy.
