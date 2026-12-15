# Sentence audio guide and Anki field setup

## Decisions

| Topic | Behavior |
|---|---|
| First successful start | Open the same skippable guide once after capture starts successfully from Audio settings or the bubble. Closing it returns to the launch context. Denied consent and failed starts leave the first-start guide pending. |
| Repeat access | Open the guide from Recording sentences in Audio and the sentence-audio tile in Hidden features. |
| Start eligibility | Require the selected language's active Anki setup to use `{sentence-audio}`. When the requirement is unmet, offer a direct route to that language's Anki setup from Audio settings and the bubble. |
| Switch language during capture | Keep capture running and keep Stop available. For a language without a usable audio field, offer setup and omit sentence audio from its Add choices. Returning to a configured language restores eligibility subject to the existing scan rules. |
| Manual stop | Keep the current interaction. Explain preserved scan audio and its Add entry point in the guide. |
| Guide format | Animated pages with swipe, Back and Next. Lead with one complete example and end with optional controls and recovery. |
| Screenshot parity | Gate screenshot-specific Add labels, defaults and actions on `{screenshot}` in the active target template. Keep the saved default available when the field returns. |

This plan updates activation in the [original sentence audio plan](2026-11-19-sentence-audio-recording.md#2-binding-decisions). Capture remains shared across languages. The active note target and scan still decide whether the editor can be used. The existing recording limits, capture indicator, consent and note save flow apply.

## Guide storyboard

| Page | Animation and instruction |
|---|---|
| Set up Anki | Open Anki settings for the lookup language, show its selected deck and note type, and place `{sentence-audio}` in a field template. If the note type lacks a suitable field, add one in AnkiDroid and refresh the field list in Screenlate first. Show `{screenshot}` for the optional picture. |
| Start recording | Hold the bubble and choose Record sentences. Show the recording state after permission and consent. Show the equivalent switch in Audio. Start before scanning so recent playback is available. Some sources restrict playback capture. |
| Look up a word | Pull the bubble over the video's subtitles. Look up a word, tap Add, crop the screenshot if chosen, and show the waveform. Mention optional video auto-pause. With the editor default off, hold Add and choose audio. Show picture and combined choices when configured. |
| Record the rest of the phrase | Show the first half on the waveform. Keep capture running and the editor open. Tap Play outside the editor, let the speaker finish, then tap Refresh. Show the new sound to the right of the original selection and extend the trim handle to include it. |
| Remove the recorded pause | Show speech on both sides of the pause. Find silence creates a draft. Adjust the dashed handles, tap Apply, and preview across the join. Demonstrate Cut as a fallback and show Undo. |
| Listen and save | Move the outer handles to the beginning and end of the phrase. Play Result, compare with Original, then tap Add and show the saved-note book icon when the editor closes. Show Without audio as an available save choice. |
| More editor controls | Demonstrate zoom, pan, focus-on-selection, seek, fine step nudging with optional Auto preview, playback/export speed (`1×` / `0.75×`), and expanding, collapsing and dragging the bar in separate beats. Use the editor's visual controls and keep prior changes visible where applicable. |
| Stop recording | Show a long press on the bubble, choosing Stop recording sentences, and dismissal of the menu and recording dot. Give one short text tip about adding the already-recorded fragment with + while that scan is open. |

Use the existing Compose guide style, localized controls and illustrative waveform or player visuals. Each animation has a static frame and equivalent text. Support reduced motion, narrow and landscape layouts, large text, right-to-left navigation, screen readers and e-ink rendering. Use bundled fixture text and waveform data.

## Implementation sequence

1. Make Audio settings resolve eligibility for its shown language. Share the start rule with the overlay service using the initiating language. Bubble actions use the current lookup language. Recheck the intended language's setup after asynchronous consent. Route setup actions to that language in the existing Anki screen. Distinguish missing setup or marker from a provider error through the existing Anki status and check UI.
2. Keep Stop available independently of start eligibility. Verify language and template changes during recording, including a return to a configured language. Preserve fixed targets and cancellation for note operations already in progress.
3. Use effective screenshot availability for default tap, long press, already-added actions, duplicate actions and accessibility labels. Keep the native attachment check authoritative. Explain the field requirement when the default screenshot control is unavailable. Check audio and screenshot independently.
4. Add the guide destination and a shared first-show state for both start sources. Trigger it from the successful recording transition. Handle Back, Skip, Done, rotation, reopening and return to Audio or the original foreground app. Keep guide navigation independent of capture. On Android 7–9 show the platform availability notice and keep screenshot support.
5. Add localized strings and test coverage. Update usage, architecture and the device test model for the shipped behavior.

## Verification

- Start from each entry point. Deny or cancel consent, retry successfully, close the guide and verify return navigation. Restart capture and open both manual links. Rotate during the guide.
- Configure two languages with different note types. Cover a missing marker, a valid marker, changing the active type and switching languages while recording. Verify setup opens for the intended language and Stop works even when Start would be blocked.
- Exercise screenshot present and absent with both defaults, audio present and absent, and new, duplicate and already-added note states. Verify the labels and choices match the actual crop, editor and media handling.
- On a device with a disposable local collection, record a fixture phrase split by a video pause. Look up a word, optionally crop the screenshot, resume playback with the editor visible, refresh, extend the trim, apply and preview the cut, then save an audible clip. Verify the stop-and-add example as well.
- Run affected Kotlin and popup page tests, Android lint and device checks for the guide layout, controls, navigation and both start paths.

## Changelog

- 2026-12-08. Recorded first-start and repeat entry points, active-language start eligibility, continued capture across language switches, current manual-stop behavior, paged guide content and screenshot parity.
- 2026-12-15. Updated page 7 (`More editor controls`) copy across all 27 locales and `EditorControlsScene` to cover the focus-on-selection zoom button, collapsible fine boundary nudging with Auto preview, draggable collapsed bar, and real speed presets (`1×` / `0.75×`); aligned Russian guide terms («плавающая кнопка», «Без аудио»).
- 2026-12-16. Owner confirmed separate animation beats for every additional control on page 7 and a single stop-recording animation on page 8. Keep the saved scan fragment in a short text tip. Redraw the sample waveform and handles to match the editor and show touch contact during manual gestures.
- 2026-12-16. Match the editor follow-up by showing the Refresh viewport extension, pause confirmation below the waveform, two-handle fine-tuning button, and inward arrows in the wide editor.
