# Popup help and Anki shortcuts

| Topic | Decision |
|---|---|
| Anki attachments | Offer field setup beside available Picture and Audio toggles when the active note type lacks the corresponding marker. Leave the existing export and attachment defaults intact. |
| Required templates | Explain the existing setup and error behavior. Do not require a fixed word or sentence marker. |
| Last saved note | Share the latest successful creation or update across languages, scans, and service restarts. Hide it until an ID is known. Read the current ID on tap, and open the browser in the package that supplies the notes. Handle deleted notes safely. |
| Popup help | Put duplicate symbols beside the Anki tip and less common icons in expandable popup help. Use a short description on hold for actions without their own menu. Slightly widen the dashed book gaps. |
| Yomitan | Share a help dialog with a short explanation and the official site between Tips & gestures and the import card. |
| Short Auto preview | Play the entire selected clip when it lasts up to five seconds at the current playback speed. In Result, use kept audio and the chosen speed. In Original, use the uncut selection at 1×. Keep contextual listening for longer clips. |
| Anki image picker | Open the system photo picker first and automatically try the system file picker when that launch fails. Ask for images only. If neither picker opens, show an error and restore the pending note's controls. |
| Anki image source failures | Keep the floating bar or the current crop frame when Paste fails or Gallery returns without an image. Explain failed actions. Recover from an unreadable selected image or preview so the note can use another image or be added without one. Report an unsuccessful transfer to AnkiDroid and keep an existing image field on update. |
| Anki write confirmation | Show a ring on the entry's Anki button while awaiting the write. Restore it only for the same language, headword, reading and sentence. After 10 seconds, clear the ring, say that the save may still finish, and allow another manual attempt. Use the normal duplicate policy on subsequent scans. |

Verify missing and available attachment states, duplicate actions, last-note creation versus update, popup gestures, and the five-second threshold in Result and Original.

2026-12-17: The owner changed the shortcut to follow updates as well as additions. At large system text sizes, wrap and scale the bubble menu, show a scroll cue above clipped Add actions, and give the audio guide a two-line toolbar title and a shorter illustration.

2026-12-19: The owner selected automatic fallback to Files after a photo picker launch failure. Closing an open picker returns to the note without an error.

2026-12-20: The owner reported that Paste could hide the note's controls and requested recovery for other failed image actions and previews.

2026-12-20: The owner selected a 10-second feedback deadline for an outstanding AnkiDroid write.

2026-12-20: The owner clarified that the deadline must allow another manual attempt, even before the outstanding reply. The indicator follows the exact note context. A new scan uses the ordinary duplicate setting after confirmation. A fast scan after switching the bubble language must use the newly selected profile.
