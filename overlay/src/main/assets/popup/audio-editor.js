'use strict';

/**
 * Sentence Audio Editor for Screenlate overlay popup.
 *
 * Implements the approved mockup layout and gestures:
 * - Full-history overview bar with continuous viewport drag and no grab-jump.
 * - Zoomed waveform with pan, pinch/button zoom, tap-to-seek, start/end handles, and cut intervals.
 * - Draggable playhead caret that hides when offscreen.
 * - Non-destructive edits: outer phrase bounds + shaded exclusion cuts.
 * - Mode toggle: Result (skips cuts) vs Original.
 * - Silence proposal search and review.
 * - Append-only Refresh preserving edits.
 * - Cancel with dirty confirmation.
 */
var AudioEditor = (() => {
    const editor = document.getElementById('audio-editor');
    const pill = document.getElementById('sl-editor-pill');
    const dialogLayer = document.getElementById('sl-dialog-layer');
    const dialogTitle = document.getElementById('sl-dialog-title');
    const dialogBody = document.getElementById('sl-dialog-body');
    const dialogActions = document.getElementById('sl-dialog-actions');

    const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5];
    const DEFAULT_SPEED = 1;
    const NUDGE_STEPS_MS = [20, 50, 100, 200, 500, 1000];
    const DEFAULT_NUDGE_STEP_MS = 100;
    const HOLD_DELAY_MS = 380;
    const HOLD_REPEAT_MS = 110;
    const AUTO_PREVIEW_DEBOUNCE_MS = 220;
    const AUTO_PREVIEW_FULL_SEC = 5;
    const AUTO_PREVIEW_START_SEC = 3.0;
    const AUTO_PREVIEW_END_SEC = 1.5;
    const AUTO_PREVIEW_CUT_BEFORE_SEC = 1.0;
    const AUTO_PREVIEW_CUT_AFTER_SEC = 1.0;
    const AUTO_PREVIEW_ORIG_NEAR_SEC = 0.5;
    const AUTO_PREVIEW_ORIG_FAR_SEC = 1.0;
    const TARGET_SEAM_PX = 26;
    const SEAM_SCALE = 0.5;
    const MERGE_GAP_SECONDS = 0.1;

    const state = {
        isOpen: false,
        operation: null,
        sequence: 0,
        previewSequence: 0,
        initialSequence: 0,
        sourceRevision: 0,
        phase: "editing",
        sampleRate: 48000,
        scanFrame: 0,
        totalFrames: 0,
        sourceStart: 0,
        sourceEnd: 0,
        a: 0,
        b: 0,
        cursor: 0,
        view: 0,
        width: 0,
        cuts: [],
        suggestions: [],
        mode: 'result',
        speed: DEFAULT_SPEED,
        fineControlsOpen: false,
        nudgeStepMillis: DEFAULT_NUDGE_STEP_MS,
        autoPreview: false,
        playing: false,
        expanded: false,
        collapsed: false,
        limit: false,
        reason: null,
        remainingMillis: 0,
        newFrames: 0,
        overviewSummary: [],
        detailSummary: null,
        dirty: false,
        activeCut: -1,
        activeSuggestion: -1,
        minPauseSeconds: 1.5,
        edgeMarginMillis: 150,
        labels: {},
    };

    const undo = [];
    let initialBaseline = null;
    let restoreFocus = null;
    let activeDialogKind = null;
    let silenceRequestCount = 0;
    let silenceFromKeyboard = false;
    let suggestionOrigin = 'silence';
    let lastSentEdit = null;
    let activeHandleDrag = null;
    let activeHold = null;
    let revealAppendedTail = false;
    let handledHoldClickBtn = null;
    let handledHoldClickTimer = null;
    let autoPreviewTimer = null;
    let seamMarkup = '';
    let gestureRevision = 0;
    let waveformRequest = 0;
    let waveformKey = '';
    let waveformFrame = null;
    let scrollbarFrame = null;
    let lastStatusWrapKey = '';
    let lastTotalHtml = null;
    let lastCutsHtml = null;
    let overviewBaseState = null;
    let resetWaveWrapTracking = null;
    let isWaveInteracting = () => false;
    let toastTimeout = null;
    let tooltipTimeout = null;
    let suppressClickButton = null;
    let lastFitWidth = 0;
    let lastFitHeight = 0;
    let hasHostBounds = false;
    let hostGeneration = 0;
    let hostMaxWidth = 0;
    let hostMaxHeight = 0;
    let hostTargetWidth = 0;
    let hostTargetHeight = 0;
    let awaitingHostResize = false;
    let resizeSettleTimeout = null;

    function resetFitCache() {
        lastFitWidth = 0;
        lastFitHeight = 0;
    }

    function beginHostResizeWait() {
        resetFitCache();
        awaitingHostResize = true;
        if (resizeSettleTimeout !== null) clearTimeout(resizeSettleTimeout);
        resizeSettleTimeout = setTimeout(() => {
            resizeSettleTimeout = null;
            awaitingHostResize = false;
            if (state.isOpen && !state.collapsed) reportPreferredSize();
        }, 180);
    }

    function applyHostBoundsClasses() {
        if (!editor || !hasHostBounds) return;
        editor.classList.toggle('sl-short-window', !state.expanded && hostMaxHeight > 420 && hostMaxHeight <= 520);
        editor.classList.toggle('sl-tiny-window', hostMaxHeight > 0 && hostMaxHeight <= 420);
    }

    function setHostBounds(generation, maxWidth, maxHeight, targetWidth, targetHeight, expanded) {
        hasHostBounds = true;
        if (typeof document !== 'undefined' && document.documentElement) {
            document.documentElement.dataset.editorHostBounds = 'true';
        }
        hostGeneration = Number(generation) || 0;
        hostMaxWidth = Number(maxWidth) || 0;
        hostMaxHeight = Number(maxHeight) || 0;
        if (typeof targetWidth === 'boolean') {
            expanded = targetWidth;
            targetWidth = hostMaxWidth;
            targetHeight = hostMaxHeight;
        }
        hostTargetWidth = Number(targetWidth) || hostMaxWidth;
        hostTargetHeight = Number(targetHeight) || hostMaxHeight;
        if (expanded !== undefined) state.expanded = Boolean(expanded);
        resetFitCache();
        lastStatusWrapKey = '';
        applyHostBoundsClasses();
        const w = typeof window !== 'undefined' ? window.innerWidth : 0;
        const h = typeof window !== 'undefined' ? window.innerHeight : 0;
        const sizeMismatch = w > 0 && h > 0 &&
            ((hostTargetWidth > 0 && Math.abs(w - hostTargetWidth) > 6) ||
             (hostTargetHeight > 0 && Math.abs(h - hostTargetHeight) > 6));
        if (resizeSettleTimeout !== null) clearTimeout(resizeSettleTimeout);
        resizeSettleTimeout = null;
        if (sizeMismatch) {
            beginHostResizeWait();
        } else {
            awaitingHostResize = false;
        }
        if (state.isOpen && !state.collapsed) render();
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function hideMessage() {
        if (toastTimeout !== null) clearTimeout(toastTimeout);
        toastTimeout = null;
        const toast = document.querySelector('.sl-toast');
        if (toast) toast.hidden = true;
    }

    function showMessage(message, transient = false) {
        hideMessage();
        const toast = document.querySelector('.sl-toast');
        if (!toast) return;
        toast.textContent = message;
        toast.hidden = false;
        if (transient) toastTimeout = setTimeout(hideMessage, 3500);
    }

    function hideTooltip() {
        if (tooltipTimeout !== null) clearTimeout(tooltipTimeout);
        tooltipTimeout = null;
        suppressClickButton = null;
        const tip = document.getElementById('sl-tooltip');
        if (tip) tip.hidden = true;
    }

    function resolveSpeed(value) {
        const n = Number(value);
        if (!Number.isFinite(n)) return DEFAULT_SPEED;
        const found = SPEEDS.find(s => Math.abs(s - n) < 0.001);
        return found !== undefined ? found : DEFAULT_SPEED;
    }

    function formatSpeed(value) {
        return String(resolveSpeed(value)) + '×';
    }

    function resolveNudgeStep(value) {
        const n = Number(value);
        if (!Number.isFinite(n)) return DEFAULT_NUDGE_STEP_MS;
        return NUDGE_STEPS_MS.includes(n) ? n : DEFAULT_NUDGE_STEP_MS;
    }

    function precisionDecimals() {
        return state.nudgeStepMillis < 100 ? 2 : 1;
    }

    function formatStepValue(ms) {
        const resolved = resolveNudgeStep(ms);
        const numStr = resolved === 1000 ? '1' : String(resolved / 1000);
        return labelOf('audio_editor_seconds_short', '%1$s s').replace('%1$s', numStr);
    }

    function cancelAutoPreview() {
        if (autoPreviewTimer !== null) {
            clearTimeout(autoPreviewTimer);
            autoPreviewTimer = null;
        }
    }

    function clearHandledHoldClick() {
        if (handledHoldClickTimer !== null) {
            clearTimeout(handledHoldClickTimer);
            handledHoldClickTimer = null;
        }
        handledHoldClickBtn = null;
    }

    function scheduleClearHandledHoldClick(btn) {
        if (handledHoldClickTimer !== null) clearTimeout(handledHoldClickTimer);
        handledHoldClickTimer = setTimeout(() => {
            handledHoldClickTimer = null;
            if (handledHoldClickBtn === btn) handledHoldClickBtn = null;
        }, 50);
    }

    function cancelActiveHold() {
        if (!activeHold) return;
        const hold = activeHold;
        activeHold = null;
        if (hold.delayTimer !== null) clearTimeout(hold.delayTimer);
        if (hold.repeatTimer !== null) clearInterval(hold.repeatTimer);
        if (hold.el && hold.pointerId !== undefined && typeof hold.el.releasePointerCapture === 'function') {
            try { hold.el.releasePointerCapture(hold.pointerId); } catch (_) {}
        }
    }

    function finishActiveHold({ commit = true, schedulePreview = false } = {}) {
        if (!activeHold) return;
        const hold = activeHold;
        cancelActiveHold();
        if (handledHoldClickBtn === hold.el) scheduleClearHandledHoldClick(hold.el);
        if (commit && typeof hold.commit === 'function') {
            hold.commit(schedulePreview);
        }
        if (state.isOpen && !state.collapsed) reportPreferredSize();
    }

    function showTooltip(button) {
        const text = button && (button.getAttribute('data-tooltip') || button.getAttribute('aria-label'));
        const tip = document.getElementById('sl-tooltip');
        if (!editor || !tip || !text) return;
        if (tooltipTimeout !== null) clearTimeout(tooltipTimeout);
        tooltipTimeout = null;
        tip.textContent = text;
        tip.style.left = '0px';
        tip.style.top = '0px';
        tip.hidden = false;
        const editorRect = editor.getBoundingClientRect();
        const btnRect = button.getBoundingClientRect();
        const tipWidth = tip.offsetWidth || 120;
        const tipHeight = tip.offsetHeight || 26;
        if (editorRect.width > 0 && editorRect.height > 0) {
            const center = (btnRect.left - editorRect.left) + (btnRect.width / 2);
            const left = clamp(center - tipWidth / 2, 8, Math.max(8, editorRect.width - tipWidth - 8));
            const above = (btnRect.top - editorRect.top) - tipHeight - 6;
            const below = (btnRect.bottom - editorRect.top) + 6;
            const top = above >= 6 ? above : Math.min(below, Math.max(6, editorRect.height - tipHeight - 6));
            tip.style.left = Math.round(left) + 'px';
            tip.style.top = Math.round(top) + 'px';
        }
        tooltipTimeout = setTimeout(hideTooltip, 2200);
    }

    function updateScrollbar() {
        const content = document.getElementById('sl-editor-content');
        const scrollbar = document.getElementById('sl-scrollbar');
        const thumb = document.getElementById('sl-scrollbar-thumb');
        const hint = document.getElementById('sl-scroll-hint');
        const topHint = document.getElementById('sl-scroll-hint-top');
        if (!content || !scrollbar || !thumb || !hint || !topHint) return;
        const maxScroll = content.scrollHeight - content.clientHeight;
        if (!state.isOpen || state.collapsed || maxScroll <= 2 || content.clientHeight <= 0) {
            scrollbar.hidden = true;
            hint.hidden = true;
            topHint.hidden = true;
            return;
        }
        scrollbar.hidden = false;
        hint.hidden = (maxScroll - content.scrollTop) <= 2;
        topHint.hidden = content.scrollTop <= 2;
        const trackHeight = scrollbar.clientHeight || Math.max(24, content.clientHeight - 8);
        const thumbHeight = clamp(Math.round((content.clientHeight / content.scrollHeight) * trackHeight), 24, trackHeight);
        const maxThumbTop = Math.max(0, trackHeight - thumbHeight);
        const thumbTop = Math.round(clamp(content.scrollTop / maxScroll, 0, 1) * maxThumbTop);
        thumb.style.height = thumbHeight + 'px';
        thumb.style.transform = `translateY(${thumbTop}px)`;
    }

    function revealCutActions() {
        const content = document.getElementById('sl-editor-content');
        const actions = document.getElementById('sl-suggestions');
        if (!content || !actions || actions.hidden) return;
        const viewport = content.getBoundingClientRect();
        const panel = actions.getBoundingClientRect();
        const topDelta = panel.top - viewport.top;
        const bottomDelta = panel.bottom - viewport.bottom;
        if (topDelta < 0 || bottomDelta > 0) {
            const delta = topDelta < 0 ? topDelta : bottomDelta;
            content.scrollTop = clamp(content.scrollTop + delta, 0, content.scrollHeight - content.clientHeight);
            updateScrollbar();
        }
    }

    function presentCutActions(keyboardTrigger) {
        const operation = state.operation;
        const request = silenceRequestCount;
        const label = document.getElementById('sl-suggestion-label');
        const announcement = document.getElementById('sl-silence-announcement');
        if (announcement && label) announcement.textContent = label.textContent;
        requestAnimationFrame(() => {
            if (!state.isOpen || state.collapsed || operation !== state.operation || request !== silenceRequestCount) return;
            revealCutActions();
            if (keyboardTrigger && label && document.activeElement === keyboardTrigger) {
                label.focus({ preventScroll: true });
            }
        });
    }

    const clamp = (n, min, max) => Math.max(min, Math.min(max, n));
    const sourceSpan = () => Math.max(1, state.sourceEnd - state.sourceStart);
    function waveWidthPx() {
        const svg = typeof document !== 'undefined' ? document.getElementById('sl-wave') : null;
        return Math.max(1, (svg && svg.clientWidth) || 340);
    }
    function getCollapsedCuts() {
        if (!state.isOpen || state.mode === 'original') return [];
        const active = state.cuts[state.activeCut];
        const out = [];
        for (const row of normalizedCuts()) {
            // Expand the cut currently selected for adjustment to linear scale.
            if (active && !(row[1] <= active[0] || row[0] >= active[1])) continue;
            out.push({ start: row[0], end: row[1] });
        }
        return out;
    }
    function buildTimelineMap(widthPx = waveWidthPx(), widthOverride = null) {
        // Moving a trim or cut edge must not change the frame mapped to the pointer.
        if (activeHandleDrag && activeHandleDrag.map) return activeHandleDrag.map;
        const w = Math.max(1, widthPx || 340);
        const start = state.sourceStart !== undefined ? state.sourceStart : 0;
        const end = state.sourceEnd !== undefined ? state.sourceEnd : state.totalFrames;
        const span = Math.max(1, end - start);
        const collapsed = getCollapsedCuts();
        const numSeams = collapsed.length;
        const seamPx = numSeams > 0
            ? Math.min(
                TARGET_SEAM_PX,
                Math.max(4, Math.floor((w * 0.55) / numSeams)),
                Math.max(1, Math.floor((w * 0.85) / numSeams))
            )
            : 0;
        const seamFrames = collapsed.map(s => (s.end - s.start) * SEAM_SCALE).sort((a, b) => b - a);
        let scalableFrames = span;
        for (const s of collapsed) scalableFrames -= (s.end - s.start) * (1 - SEAM_SCALE);
        // Fit the full source. Long seams take a fixed width and shorter seams still scale with zoom.
        let fixedWidth = 0;
        for (const frames of seamFrames) {
            if (frames * (w - fixedWidth) <= seamPx * scalableFrames) break;
            scalableFrames -= frames;
            fixedWidth += seamPx;
        }
        const minLinearWidth = Math.min(state.sampleRate || 48000, span);
        const maxWidth = (Math.max(1, scalableFrames) * w) / Math.max(1, w - fixedWidth);
        const minWidth = Math.min(state.sampleRate || 48000, maxWidth);
        const rawWidth = widthOverride !== null && widthOverride !== undefined ? widthOverride : state.width;
        const isFullOut = rawWidth === null || rawWidth === undefined || rawWidth >= span - 0.5;
        const effWidth = (collapsed.length > 0 && isFullOut)
            ? maxWidth
            : clamp(rawWidth || maxWidth, minWidth, maxWidth);
        const scale = w / Math.max(1, effWidth);

        const segments = [];
        let cur = start;
        let worldPos = 0;
        for (const s of collapsed) {
            const ca = clamp(s.start, cur, end);
            const cb = clamp(s.end, ca, end);
            if (ca > cur) {
                const lenPx = (ca - cur) * scale;
                segments.push({ type: 'active', start: cur, end: ca, worldStart: worldPos, worldLen: lenPx });
                worldPos += lenPx;
            }
            if (cb > ca) {
                const cutIdx = state.cuts.findIndex(c => {
                    const cs = Math.max(state.a, c[0]);
                    const ce = Math.min(state.b, c[1]);
                    return ce > cs && !(cb <= cs || ca >= ce);
                });
                const lenPx = Math.min(seamPx, (cb - ca) * scale * SEAM_SCALE);
                segments.push({ type: 'seam', cutIndex: cutIdx, start: ca, end: cb, worldStart: worldPos, worldLen: lenPx });
                worldPos += lenPx;
            }
            cur = cb;
        }
        if (cur < end || segments.length === 0) {
            const lenPx = Math.max(0, end - cur) * scale;
            segments.push({ type: 'active', start: cur, end, worldStart: worldPos, worldLen: lenPx });
            worldPos += lenPx;
        }
        return { w, start, end, span, effWidth, minWidth, maxWidth, minLinearWidth, scale, worldTotal: Math.max(1, worldPos), segments };
    }
    const boundedLinearWidth = (width, map = buildTimelineMap()) => clamp(width, map.minLinearWidth, map.span);
    function frameToWorldX(frame, map) {
        if (frame <= map.start) return 0;
        if (frame >= map.end) return map.worldTotal;
        for (const seg of map.segments) {
            if (frame <= seg.end) {
                const segSpan = seg.end - seg.start;
                if (segSpan <= 0) return seg.worldStart;
                return seg.worldStart + ((frame - seg.start) / segSpan) * seg.worldLen;
            }
        }
        return map.worldTotal;
    }
    function worldXToFrame(wx, map) {
        if (wx <= 0) return map.start;
        if (wx >= map.worldTotal) return map.end;
        for (const seg of map.segments) {
            if (wx <= seg.worldStart + seg.worldLen) {
                if (seg.worldLen <= 0) return seg.start;
                return seg.start + ((wx - seg.worldStart) / seg.worldLen) * (seg.end - seg.start);
            }
        }
        return map.end;
    }
    function viewWorldX(map) {
        return clamp(frameToWorldX(state.view, map), 0, Math.max(0, map.worldTotal - map.w));
    }
    function frameToX(frame, map, viewWx) {
        return frameToWorldX(frame, map) - viewWx;
    }
    function xToFrame(px, map, viewWx) {
        return worldXToFrame(viewWx + px, map);
    }
    function isFrameInSeam(frame, map) {
        for (const seg of map.segments) {
            if (seg.type === 'seam' && frame >= seg.start && frame < seg.end) return true;
        }
        return false;
    }
    const boundedWidth = (width, map = buildTimelineMap()) => clamp(width, map.minWidth, map.maxWidth);
    const boundedView = (view, map = buildTimelineMap()) => {
        const wx = clamp(frameToWorldX(view, map), 0, Math.max(0, map.worldTotal - map.w));
        return worldXToFrame(wx, map);
    };
    function viewForAnchorAt(anchorFrame, screenPx, map = buildTimelineMap()) {
        const targetAnchorWx = frameToWorldX(anchorFrame, map);
        const clampedPx = clamp(screenPx, 0, map.w);
        const targetViewWx = clamp(targetAnchorWx - clampedPx, 0, Math.max(0, map.worldTotal - map.w));
        return worldXToFrame(targetViewWx, map);
    }
    const editable = () => state.isOpen && ['editing', 'failed'].includes(state.phase);
    function pointerFraction(event, element) {
        const rect = element.getBoundingClientRect();
        return rect.width > 0 && Number.isFinite(event.clientX) ? clamp((event.clientX - rect.left) / rect.width, 0, 1) : null;
    }
    function pointerFrame(event, element) {
        const frac = pointerFraction(event, element);
        if (frac === null) return null;
        const map = buildTimelineMap();
        return xToFrame(frac * map.w, map, viewWorldX(map));
    }
    function moveBoundary(key, frame) {
        const rounded = Math.round(frame);
        if (key === 'a') state.a = clamp(rounded, state.sourceStart, state.b - Math.min(1, state.b - state.sourceStart));
        else state.b = clamp(rounded, state.a + Math.min(1, state.sourceEnd - state.a), state.sourceEnd);
    }


    function send(action, payload = {}) {
        if (!state.isOpen || (!window.ScreenlateBridge || !window.ScreenlateBridge.onAudioEditorCommand)) return false;
        const presentationActions = ['expand', 'collapse', 'drag', 'fit', 'nudgeSettings'];
        const openingAllowed = ['ready', 'cancel', 'without', 'settings', ...presentationActions];
        const exportingAllowed = ['cancel', 'without', ...presentationActions];
        if (state.phase === 'opening' && !openingAllowed.includes(action)) return false;
        if (state.phase === 'exporting' && !exportingAllowed.includes(action)) return false;
        const needsEdit = ['edit', 'play', 'seek', 'save', 'silence', 'refresh', 'silenceSettings', 'speed'].includes(action);
        const committed = (activeHandleDrag && activeHandleDrag.snapshot) || state;
        const edit = needsEdit ? {
            selection: [Math.round(committed.a), Math.round(committed.b)],
            exclusions: normalizedCuts(committed.a, committed.b, committed.cuts).map(c => c.map(Math.round)),
            cursor: Math.round(state.cursor), mode: state.mode, speed: state.speed,
        } : {};
        const seq = presentationActions.includes(action) ? state.sequence : ++state.sequence;
        const packet = JSON.stringify({
            operation: state.operation, sequence: seq, sourceRevision: state.sourceRevision,
            action, ...edit, ...payload,
        });
        if (packet.length > 65000) {
            showMessage(labelOf('audio_editor_export_failed', 'Could not export the recording. Adjust the selection or cuts and try again.'), true);
            return false;
        }
        if (['play', 'seek', 'pause', 'edit', 'save'].includes(action) || (action === 'speed' && payload.restartPreview)) {
            state.previewSequence = seq;
        }
        if (['ready', 'edit', 'play', 'seek', 'pause', 'save', 'silence', 'refresh', 'silenceSettings', 'speed'].includes(action)) state.initialSequence = seq;
        ScreenlateBridge.onAudioEditorCommand(packet);
        return true;
    }

    function receive(data) {
        if (!state.isOpen || data.operation !== state.operation) return;
        if (data.closed) { close(); return; }
        if (data.sequence !== undefined && data.sequence < state.sequence) return;
        if (data.initialSequence !== undefined && (data.initialSequence !== state.initialSequence || state.suggestions.length > 0)) return;
        if (data.initialSelection && activeHandleDrag && activeHandleDrag.snapshot) {
            activeHandleDrag.initialUpdate = data;
            return;
        }
        const previewOnly = data.phase === undefined &&
            data.speed === undefined &&
            !data.initialSelection &&
            !data.timeline &&
            !data.waveform &&
            !data.status &&
            !data.refresh &&
            data.proposals === undefined &&
            !data.error &&
            (data.cursor !== undefined || data.playing !== undefined);
        if (previewOnly) {
            if (data.previewSequence === undefined || data.previewSequence === state.previewSequence) {
                if (data.cursor !== undefined) updateCursor(data.cursor);
                if (data.playing !== undefined) setPlaying(data.playing);
            }
            return;
        }
        if (data.phase !== undefined) {
            if (data.phase === 'exporting' && state.phase !== 'exporting') {
                finishActiveHold({ commit: true, schedulePreview: false });
                cancelAutoPreview();
                hideMessage();
            }
            state.phase = data.phase;
        }
        if (data.speedSequence === state.sequence && data.speed !== undefined) {
            state.speed = resolveSpeed(data.speed);
            if (!data.timeline) render();
        }
        if (data.initialSelection) {
            state.a = data.initialSelection[0]; state.b = data.initialSelection[1];
            state.cursor = state.a;
            state.cuts = data.initialCuts || [];
            initialBaseline = { a: state.a, b: state.b, cuts: state.cuts.map(c => c.slice()) };
            lastSentEdit = JSON.stringify([Math.round(state.a), Math.round(state.b), normalizedCuts()]);
        }
        if (data.timeline) {
            if (data.timeline.sourceRevision < state.sourceRevision) return;
            if (data.timeline.sourceRevision !== state.sourceRevision) {
                // Refresh appends frames without moving the draft's source ranges.
                silenceRequestCount++;
                state.detailSummary = null;
                state.overviewSummary = [];
            }
            state.sourceRevision = data.timeline.sourceRevision;
            updateTimeline(data.timeline, Boolean(data.refresh && data.refresh.addedFrames > 0));
        }
        if (data.waveform && data.waveform.sourceRevision === state.sourceRevision) {
            let needsRender = false;
            if (data.waveform.overview) {
                state.overviewSummary = data.waveform.overview;
                needsRender = true;
            }
            if (data.waveform.request === waveformRequest) {
                state.detailSummary = data.waveform;
                needsRender = true;
            }
            if (needsRender) render();
        }
        if (data.status) {
            const status = data.status;
            if (status.newFrames !== undefined) state.newFrames = status.newFrames;
            if (status.limit !== undefined) state.limit = Boolean(status.limit);
            if (status.remainingMillis !== undefined) state.remainingMillis = status.remainingMillis;
            if (status.recording !== undefined) state.recording = Boolean(status.recording);
            if (status.reason !== undefined) state.reason = status.reason;
            if (renderStatus()) {
                updateScrollbar();
                reportPreferredSize();
            }
        }
        if (data.refresh) {
            const result = data.refresh;
            const parts = [];
            if (result.addedFrames > 0) parts.push(labelOf('audio_editor_refreshed_toast', 'Added %1$s. Selection and cuts preserved.')
                .replace('%1$s', formatTime(result.addedFrames / state.sampleRate)));
            if (result.sealed) parts.push(result.limit ?
                labelOf('audio_editor_limit_toast', 'Fragment limit reached. No further audio can be added.') :
                labelOf('audio_editor_recording_stopped', 'Recording stopped'));
            else if (!result.addedFrames) parts.push(labelOf('audio_editor_no_new_toast', 'No new audio yet.'));
            showMessage(parts.join(' '), true);
        }
        if (data.initialSelection && !data.timeline) render();
        if (data.previewSequence === undefined || data.previewSequence === state.previewSequence) {
            if (data.cursor !== undefined) updateCursor(data.cursor);
            if (data.playing !== undefined) setPlaying(data.playing);
        }
        if (data.proposals !== undefined) setSilenceProposals(data.request, data.proposals);
        if (data.error) {
            showMessage(data.error);
        }
        updateBusy();
        requestWaveform();
    }

    function updateUndoButton() {
        const undoBtn = document.getElementById('sl-action-undo');
        if (undoBtn) {
            const disabled = ['exporting', 'opening'].includes(state.phase) || !editable() || undo.length === 0;
            undoBtn.setAttribute('aria-disabled', String(disabled));
        }
    }

    function updateBusy() {
        const busy = ['exporting', 'opening'].includes(state.phase);
        if (busy) {
            closeSpeedMenu(false);
            closeTargetMenu(false);
            finishActiveHold({ commit: true, schedulePreview: false });
            cancelAutoPreview();
        }
        for (const id of ['sl-action-add', 'sl-action-play', 'sl-action-refresh', 'sl-action-cut',
            'sl-action-silence', 'sl-action-accept-silence', 'sl-action-speed', 'sl-action-fit-selection',
            'sl-action-fine-tune', 'sl-nudge-target', 'sl-action-auto-preview',
            'sl-nudge-start-earlier', 'sl-nudge-start-later', 'sl-nudge-end-earlier', 'sl-nudge-end-later']) {
            const el = document.getElementById(id);
            if (el) el.disabled = busy;
        }
        const stepIdx = NUDGE_STEPS_MS.indexOf(resolveNudgeStep(state.nudgeStepMillis));
        const decBtn = document.getElementById('sl-step-dec');
        const incBtn = document.getElementById('sl-step-inc');
        if (decBtn) decBtn.disabled = busy || stepIdx <= 0;
        if (incBtn) incBtn.disabled = busy || stepIdx >= NUDGE_STEPS_MS.length - 1;
        updateUndoButton();
        if (editor) editor.setAttribute('aria-busy', String(busy));
        const save = document.getElementById('sl-action-add');
        if (save) save.textContent = state.phase === 'failed' ?
            labelOf('audio_editor_retry', 'Retry') : labelOf('audio_editor_add', 'Add');
    }

    function formatTime(seconds) {
        const total = Math.max(0, Math.round(seconds));
        const m = Math.floor(total / 60);
        const s = total % 60;
        return m + ':' + (s < 10 ? '0' : '') + s;
    }

    function relativeTime(frame) {
        const diffSeconds = (frame - state.scanFrame) / state.sampleRate;
        const sign = diffSeconds < 0 ? '−' : '+';
        return sign + formatTime(Math.abs(diffSeconds));
    }

    function formatPreciseTime(seconds, decimals = 1) {
        const d = decimals === 2 ? 2 : 1;
        const factor = d === 2 ? 100 : 10;
        const scaled = Math.max(0, Math.round(seconds * factor));
        const totalSeconds = Math.floor(scaled / factor);
        const frac = scaled % factor;
        const m = Math.floor(totalSeconds / 60);
        const s = totalSeconds % 60;
        const fracStr = d === 2 ? (frac < 10 ? '0' : '') + frac : String(frac);
        return m + ':' + (s < 10 ? '0' : '') + s + '.' + fracStr;
    }

    function relativePreciseTime(frame, decimals = 1) {
        const diffSeconds = (frame - state.scanFrame) / state.sampleRate;
        const d = decimals === 2 ? 2 : 1;
        const factor = d === 2 ? 100 : 10;
        const scaled = Math.round(Math.abs(diffSeconds) * factor);
        const sign = diffSeconds < 0 && scaled > 0 ? '−' : '+';
        return sign + formatPreciseTime(Math.abs(diffSeconds), d);
    }

    function invalidateSilence() {
        silenceRequestCount++;
        silenceFromKeyboard = false;
        state.suggestions = [];
        state.activeSuggestion = -1;
        suggestionOrigin = 'silence';
        const announcement = document.getElementById('sl-silence-announcement');
        if (announcement) announcement.textContent = '';
    }

    function captureEditSnapshot() {
        return {
            a: state.a,
            b: state.b,
            cuts: state.cuts.map(c => c.slice()),
            suggestions: state.suggestions.map(s => s.slice()),
            activeCut: state.activeCut,
            activeSuggestion: state.activeSuggestion,
            suggestionOrigin,
        };
    }

    function snapshotEditChanged(snap) {
        if (!snap) return false;
        if (Math.round(state.a) !== Math.round(snap.a) || Math.round(state.b) !== Math.round(snap.b)) return true;
        if (state.cuts.length !== snap.cuts.length) return true;
        for (let i = 0; i < state.cuts.length; i++) {
            const c = state.cuts[i];
            const s = snap.cuts[i];
            if (!s || Math.round(c[0]) !== Math.round(s[0]) || Math.round(c[1]) !== Math.round(s[1])) return true;
        }
        return false;
    }

    function pushUndoSnapshot(snap = null) {
        const entry = snap
            ? { a: snap.a, b: snap.b, cuts: snap.cuts.map(c => c.slice()) }
            : { a: state.a, b: state.b, cuts: state.cuts.map(c => c.slice()) };
        undo.push(entry);
        if (undo.length > 30) undo.shift();
        checkDirty();
    }

    function remember() {
        state.initialSequence = -1;
        invalidateSilence();
        pushUndoSnapshot(null);
    }

    function mergeGapFrames() {
        return Math.max(0, Math.round(MERGE_GAP_SECONDS * (state.sampleRate || 48000)));
    }

    function mergeAndNormalizeCuts(list, min = state.sourceStart, max = state.sourceEnd) {
        const rows = list
            .map(c => [clamp(Math.round(c[0]), min, max), clamp(Math.round(c[1]), min, max)])
            .filter(c => c[1] > c[0])
            .sort((x, y) => x[0] - y[0]);
        const gap = mergeGapFrames();
        const out = [];
        for (const c of rows) {
            const last = out.length ? out[out.length - 1] : null;
            if (!last) {
                out.push(c);
                continue;
            }
            const overlapping = c[0] <= last[1];
            const lastInPhrase = last[1] > state.a && last[0] < state.b;
            const currInPhrase = c[1] > state.a && c[0] < state.b;
            // Auto-merge small gaps (< 0.1 s) between neighboring exclusions inside the kept phrase.
            const smallGap = lastInPhrase && currInPhrase && last[1] > state.a && c[0] < state.b && (c[0] - last[1]) < gap;
            if (overlapping || smallGap) {
                last[1] = Math.max(last[1], c[1]);
            } else {
                out.push(c);
            }
        }
        return out;
    }

    function mergeSuggestionList(list) {
        return mergeAndNormalizeCuts(list, state.a, state.b);
    }

    function checkDirty() {
        if (!initialBaseline) {
            state.dirty = false;
            return;
        }
        const aChanged = Math.round(state.a) !== Math.round(initialBaseline.a);
        const bChanged = Math.round(state.b) !== Math.round(initialBaseline.b);
        const cutsChanged = state.cuts.length !== initialBaseline.cuts.length ||
            state.cuts.some((c, i) => {
                const b = initialBaseline.cuts[i];
                return !b || Math.round(c[0]) !== Math.round(b[0]) || Math.round(c[1]) !== Math.round(b[1]);
            });
        state.dirty = aChanged || bChanged || cutsChanged;
    }

    function normalizedCuts(a = state.a, b = state.b, cuts = state.cuts) {
        const rows = cuts
            .map(c => [Math.max(a, c[0]), Math.min(b, c[1])])
            .filter(c => c[1] > c[0])
            .sort((x, y) => x[0] - y[0]);
        const out = [];
        for (const c of rows) {
            const last = out.length ? out[out.length - 1] : null;
            if (last && c[0] <= last[1]) {
                last[1] = Math.max(last[1], c[1]);
            } else {
                out.push(c.slice());
            }
        }
        return out;
    }

    function keptIntervals(a, b, cuts) {
        const norm = normalizedCuts(a, b, cuts);
        const kept = [];
        let pos = a;
        for (const c of norm) {
            if (pos < c[0]) kept.push([pos, c[0]]);
            pos = c[1];
        }
        if (pos < b) kept.push([pos, b]);
        return kept;
    }

    function keptTotalFrames(kept) {
        let total = 0;
        for (const seg of kept) total += (seg[1] - seg[0]);
        return total;
    }

    function resultOffsetOf(kept, a, b, frame) {
        const f = clamp(frame, a, b);
        let offset = 0;
        for (const seg of kept) {
            if (f <= seg[0]) return offset;
            offset += Math.min(f, seg[1]) - seg[0];
            if (f < seg[1]) return offset;
        }
        return offset;
    }

    function sourceFrameAt(kept, b, resultOffset) {
        let remaining = Math.max(0, resultOffset);
        for (const seg of kept) {
            const len = seg[1] - seg[0];
            if (remaining < len) return seg[0] + remaining;
            remaining -= len;
        }
        return b;
    }

    function computeAutoPreviewWindow(targetKind, edge, targetRange) {
        const a = Math.round(state.a);
        const b = Math.round(state.b);
        if (b <= a) return null;
        const sr = state.sampleRate || 48000;
        if (state.mode === 'original') {
            if (b - a <= AUTO_PREVIEW_FULL_SEC * sr) {
                return { cursor: a, previewEnd: b, previewExclusions: null };
            }
            let start = a;
            let end = b;
            if (targetKind === 'clip') {
                if (edge === 'start') {
                    start = a;
                    end = Math.min(b, a + Math.round(AUTO_PREVIEW_START_SEC * sr));
                } else {
                    start = Math.max(a, b - Math.round(AUTO_PREVIEW_END_SEC * sr));
                    end = b;
                }
            } else {
                const c0 = clamp(Math.round(targetRange ? targetRange[0] : a), a, b);
                const c1 = clamp(Math.round(targetRange ? targetRange[1] : b), c0, b);
                if (edge === 'start') {
                    start = Math.max(a, c0 - Math.round(AUTO_PREVIEW_ORIG_FAR_SEC * sr));
                    end = Math.min(b, c0 + Math.round(AUTO_PREVIEW_ORIG_NEAR_SEC * sr));
                } else {
                    start = Math.max(a, c1 - Math.round(AUTO_PREVIEW_ORIG_NEAR_SEC * sr));
                    end = Math.min(b, c1 + Math.round(AUTO_PREVIEW_ORIG_FAR_SEC * sr));
                }
            }
            if (end <= start) return null;
            return { cursor: start, previewEnd: end, previewExclusions: null };
        }

        // Result mode: durations are measured in effective kept audio (skipping cuts).
        let previewCuts = null;
        let cutsForMath = state.cuts;
        if (targetKind === 'suggestion' && targetRange) {
            previewCuts = normalizedCuts(a, b, [...state.cuts, targetRange]).map(c => [Math.round(c[0]), Math.round(c[1])]);
            cutsForMath = previewCuts;
        }
        const kept = keptIntervals(a, b, cutsForMath);
        const outputFrames = keptTotalFrames(kept);
        if (outputFrames <= 0) return null;
        if (outputFrames <= AUTO_PREVIEW_FULL_SEC * sr * state.speed) {
            return { cursor: sourceFrameAt(kept, b, 0), previewEnd: b, previewExclusions: previewCuts };
        }
        let start;
        let end;
        if (targetKind === 'clip') {
            if (edge === 'start') {
                start = sourceFrameAt(kept, b, 0);
                end = sourceFrameAt(kept, b, Math.min(outputFrames, Math.round(AUTO_PREVIEW_START_SEC * sr)));
            } else {
                start = sourceFrameAt(kept, b, Math.max(0, outputFrames - Math.round(AUTO_PREVIEW_END_SEC * sr)));
                end = b;
            }
        } else {
            const c0 = clamp(Math.round(targetRange ? targetRange[0] : a), a, b);
            const seam = resultOffsetOf(kept, a, b, c0);
            start = sourceFrameAt(kept, b, Math.max(0, seam - Math.round(AUTO_PREVIEW_CUT_BEFORE_SEC * sr)));
            end = sourceFrameAt(kept, b, Math.min(outputFrames, seam + Math.round(AUTO_PREVIEW_CUT_AFTER_SEC * sr)));
        }
        const cursor = clamp(Math.round(start), a, b);
        const previewEnd = clamp(Math.round(end), cursor, b);
        if (previewEnd <= cursor) return null;
        return { cursor, previewEnd, previewExclusions: previewCuts };
    }

    function scheduleAutoPreview(targetKind, edge, targetRange) {
        cancelAutoPreview();
        if (!state.autoPreview || !editable()) return;
        const operation = state.operation;
        const rangeCopy = targetRange ? [targetRange[0], targetRange[1]] : null;
        autoPreviewTimer = setTimeout(() => {
            autoPreviewTimer = null;
            if (!state.isOpen || state.operation !== operation || !state.autoPreview || !editable()) return;
            if (activeHandleDrag || activeHold) return;
            const win = computeAutoPreviewWindow(targetKind, edge, rangeCopy);
            if (!win) return;
            state.cursor = win.cursor;
            state.playing = true;
            const payload = { previewEnd: win.previewEnd };
            if (win.previewExclusions !== null) payload.previewExclusions = win.previewExclusions;
            if (!send('play', payload)) state.playing = false;
            render();
        }, AUTO_PREVIEW_DEBOUNCE_MS);
    }

    function outputLengthSeconds() {
        const totalSelected = Math.max(0, state.b - state.a);
        const cutsTotal = normalizedCuts().reduce((acc, c) => acc + (c[1] - c[0]), 0);
        return Math.max(0, (totalSelected - cutsTotal) / state.sampleRate);
    }

    function exportedLengthSeconds() {
        return outputLengthSeconds() / (state.speed || DEFAULT_SPEED);
    }

    function roundedOutputFrames() {
        const a = Math.round(state.a);
        const b = Math.round(state.b);
        if (b <= a) return 0;
        const roundedCuts = normalizedCuts(a, b)
            .map(c => [Math.max(a, Math.round(c[0])), Math.min(b, Math.round(c[1]))])
            .filter(c => c[1] > c[0]);
        const cutsTotal = roundedCuts.reduce((acc, c) => acc + (c[1] - c[0]), 0);
        return Math.max(0, (b - a) - cutsTotal);
    }

    function requestWaveform() {
        if (!editable()) return;
        const map = buildTimelineMap();
        const viewWx = viewWorldX(map);
        const visStart = Math.max(map.start, Math.floor(xToFrame(0, map, viewWx)));
        const visEnd = Math.min(map.end, Math.ceil(xToFrame(map.w, map, viewWx)));
        if (visEnd <= visStart) return;
        const visibleSegments = [];
        for (const seg of map.segments) {
            if (seg.type !== 'active') continue;
            const s0 = Math.max(visStart, Math.floor(seg.start));
            const s1 = Math.min(visEnd, Math.ceil(seg.end));
            if (s1 > s0) visibleSegments.push([s0, s1]);
        }
        const cappedSegments = visibleSegments.length > 32 ? [] : visibleSegments;
        const fullCoverage = cappedSegments.length === 1 &&
            cappedSegments[0][0] === visStart && cappedSegments[0][1] === visEnd;

        let range = [visStart, visEnd];
        let buckets = 256;
        if (cappedSegments.length === 0 || fullCoverage) {
            // Quantize to a power-of-2 world bucket grid (ceil keeps overscanned span <= 512 buckets) so panning glides with locked peak heights.
            const visSpan = Math.max(1, visEnd - visStart);
            const qBucket = Math.max(1, Math.pow(2, Math.ceil(Math.log2(Math.max(1, visSpan / 256)))));
            const blockFrames = qBucket * 32;
            const detail = state.detailSummary;
            if (detail && !Array.isArray(detail.segments) &&
                detail.range && detail.peaks && detail.peaks.length > 0 &&
                detail.sourceRevision === state.sourceRevision &&
                detail.range[0] <= visStart && detail.range[1] >= visEnd
            ) {
                const detailFpb = (detail.range[1] - detail.range[0]) / detail.peaks.length;
                if (detailFpb <= qBucket * 1.6 && (qBucket === 1 || detailFpb >= qBucket * 0.4)) {
                    if (waveformFrame !== null) {
                        cancelAnimationFrame(waveformFrame);
                        waveformFrame = null;
                    }
                    waveformRequest++;
                    waveformKey = '';
                    return;
                }
            }
            const margin = Math.ceil((visSpan * 0.35) / blockFrames) * blockFrames;
            const reqStart = Math.max(map.start, Math.floor((visStart - margin) / blockFrames) * blockFrames);
            const reqEnd = Math.min(map.end, Math.ceil((visEnd + margin) / blockFrames) * blockFrames);
            if (reqEnd > reqStart) {
                range = [reqStart, reqEnd];
                buckets = clamp(Math.round((reqEnd - reqStart) / qBucket), 256, 512);
            }
        }

        const key = JSON.stringify([state.sourceRevision, range, (cappedSegments.length > 0 && !fullCoverage) ? cappedSegments : [], buckets]);
        if (key === waveformKey) return;
        waveformKey = key;
        const request = ++waveformRequest;
        const operation = state.operation;
        if (waveformFrame !== null) cancelAnimationFrame(waveformFrame);
        waveformFrame = requestAnimationFrame(() => {
            waveformFrame = null;
            if (state.isOpen && operation === state.operation && request === waveformRequest) {
                const payload = cappedSegments.length > 0 && !fullCoverage
                    ? { range, segments: cappedSegments, buckets, request }
                    : { range, buckets, request };
                if (!send('waveform', payload)) waveformKey = '';
            }
        });
    }

    function maxPeakInRange(peaks, rangeStart, rangeEnd, f0, f1) {
        if (!peaks || !peaks.length || rangeEnd <= rangeStart) return null;
        if (f1 < rangeStart || f0 >= rangeEnd) return null;
        const lo = Math.max(rangeStart, f0);
        const hi = Math.min(rangeEnd, Math.max(lo, f1));
        const span = rangeEnd - rangeStart;
        const i0 = clamp(Math.floor(((lo - rangeStart) / span) * peaks.length), 0, peaks.length - 1);
        const i1 = clamp(Math.floor(((hi - rangeStart) / span) * peaks.length), i0, peaks.length - 1);
        let best = peaks[i0];
        for (let k = i0 + 1; k <= i1; k++) {
            if (peaks[k] > best) best = peaks[k];
        }
        return best;
    }

    function getMaxAmplitude(f0, f1, overview) {
        const lo = Math.min(f0, f1);
        const hi = Math.max(f0, f1);
        const detail = state.detailSummary;
        if (!overview && detail) {
            if (Array.isArray(detail.segments) && detail.segments.length) {
                let best = null;
                for (const seg of detail.segments) {
                    const p = maxPeakInRange(seg.peaks, seg.range[0], seg.range[1], lo, hi);
                    if (p !== null && (best === null || p > best)) best = p;
                }
                if (best !== null) return best;
            }
            if (detail.range && detail.peaks && detail.peaks.length) {
                const p = maxPeakInRange(detail.peaks, detail.range[0], detail.range[1], lo, hi);
                if (p !== null) return p;
            }
        }
        if (!state.overviewSummary || state.overviewSummary.length === 0) return null;
        const start = state.sourceStart !== undefined ? state.sourceStart : 0;
        const end = state.sourceEnd !== undefined ? state.sourceEnd : state.totalFrames;
        return maxPeakInRange(state.overviewSummary, start, end, lo, hi);
    }

    function drawWave(svg, overview) {
        const w = svg.clientWidth || 340;
        const h = overview ? 34 : 94;
        const start = state.sourceStart !== undefined ? state.sourceStart : 0;
        const end = state.sourceEnd !== undefined ? state.sourceEnd : state.totalFrames;
        const span = Math.max(1, end - start);
        const detailMap = overview ? buildTimelineMap(waveWidthPx()) : buildTimelineMap(w);
        const detailViewWx = viewWorldX(detailMap);
        const from = overview ? start : state.view;
        const x = overview
            ? (f => ((f - start) / span) * w)
            : (f => frameToX(f, detailMap, detailViewWx));
        const visStart = overview ? from : state.view;
        const visEnd = overview ? end : xToFrame(w, detailMap, detailViewWx);

        if (overview) {
            const ovVisEnd = xToFrame(detailMap.w, detailMap, detailViewWx);
            const viewLeft = x(state.view);
            const viewWidth = Math.max(8, x(ovVisEnd) - viewLeft);
            const viewportRect = svg.querySelector('#sl-overview-viewport');
            if (viewportRect && overviewBaseState &&
                overviewBaseState.w === w &&
                overviewBaseState.start === start &&
                overviewBaseState.end === end &&
                overviewBaseState.a === state.a &&
                overviewBaseState.b === state.b &&
                overviewBaseState.scanFrame === state.scanFrame &&
                overviewBaseState.summary === state.overviewSummary &&
                overviewBaseState.summaryLen === state.overviewSummary.length
            ) {
                viewportRect.setAttribute('x', String(viewLeft));
                viewportRect.setAttribute('width', String(viewWidth));
                return;
            }
        }

        svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
        svg.setAttribute('preserveAspectRatio', 'none');
        let html = '';

        if (!overview) {
            const selLeft = Math.max(0, x(state.a));
            const selRight = Math.min(w, x(state.b));
            if (selRight > selLeft) {
                html += `<rect x="${selLeft}" y="3" width="${selRight - selLeft}" height="88" fill="var(--chip-bg)" opacity="0.6"/>`;
            }
        }

        const step = 4;
        if (overview) {
            for (let i = 1; i < w; i += step) {
                const f0 = start + ((i - 1) / w) * span;
                const f1 = start + (Math.min(w, i - 1 + step) / w) * span;
                const amplitude = getMaxAmplitude(f0, f1, true);
                if (amplitude === null) continue;
                const amp = amplitude * 11;
                const active = (f0 + f1) * 0.5 >= state.a && (f0 + f1) * 0.5 <= state.b;
                const fill = active ? 'var(--accent)' : 'var(--muted)';
                const opacity = active ? '0.9' : '0.35';
                const y = 17 - amp;
                html += `<rect x="${i}" y="${y.toFixed(1)}" width="2" height="${Math.max(2, amp * 2).toFixed(1)}" rx="1" fill="${fill}" opacity="${opacity}"/>`;
            }
        } else {
            // Anchor bars to timeline world coordinates so panning glides smoothly without aliasing flicker.
            const firstWx = Math.floor(detailViewWx / step) * step;
            for (let wx = firstWx; wx < detailViewWx + w + step; wx += step) {
                const screenX = wx - detailViewWx;
                if (screenX < -2 || screenX > w) continue;
                const f0 = worldXToFrame(wx, detailMap);
                const f1 = worldXToFrame(wx + step, detailMap);
                const fMid = (f0 + f1) * 0.5;
                if (isFrameInSeam(fMid, detailMap)) continue;
                const amplitude = getMaxAmplitude(f0, f1, false);
                if (amplitude === null) continue;
                const amp = amplitude * 33;
                const active = fMid >= state.a && fMid <= state.b;
                const fill = active ? 'var(--accent)' : 'var(--muted)';
                const opacity = active ? '0.9' : '0.35';
                const y = 47 - amp;
                html += `<rect x="${screenX.toFixed(1)}" y="${y.toFixed(1)}" width="2" height="${Math.max(2, amp * 2).toFixed(1)}" rx="1" fill="${fill}" opacity="${opacity}"/>`;
            }
        }
        if (!state.overviewSummary.length && (overview || !state.detailSummary)) {
            const y = overview ? 17 : 47;
            html += `<line x1="0" x2="${w}" y1="${y}" y2="${y}" stroke="var(--muted)" stroke-dasharray="2 6" opacity="0.35"/>`;
        }

        if (overview) {
            const selLeft = x(state.a);
            const selRight = x(state.b);
            if (selRight > selLeft) {
                html += `<rect x="${selLeft}" y="1" width="${selRight - selLeft}" height="32" fill="var(--chip-bg)" opacity="0.4"/>`;
            }
            const ovVisEnd = xToFrame(detailMap.w, detailMap, detailViewWx);
            const viewLeft = x(state.view);
            const viewWidth = Math.max(8, x(ovVisEnd) - viewLeft);
            html += `<rect id="sl-overview-viewport" x="${viewLeft}" y="2" width="${viewWidth}" height="30" rx="3" fill="none" stroke="var(--accent)" stroke-width="2"/>`;
        }

        if (!overview) {
            for (const c of normalizedCuts()) {
                const cutLeft = Math.max(0, x(c[0]));
                const cutRight = Math.min(w, x(c[1]));
                if (cutRight <= cutLeft) continue;
                const seam = detailMap.segments.some(seg => seg.type === 'seam' && !(seg.end <= c[0] || seg.start >= c[1]));
                if (!seam) {
                    html += `<rect x="${cutLeft}" y="3" width="${cutRight - cutLeft}" height="88" fill="#ffe0e5" opacity="0.85"/>`;
                    html += `<line x1="${cutLeft}" x2="${cutRight}" y1="25" y2="69" stroke="#b33b4a" stroke-width="1.5"/>`;
                }
            }
            state.suggestions.forEach((s, idx) => {
                const sLeft = Math.max(0, x(s[0]));
                const sRight = Math.min(w, x(s[1]));
                if (sRight > sLeft) {
                    const sw = idx === state.activeSuggestion ? '2' : '1.2';
                    html += `<rect x="${sLeft}" y="5" width="${sRight - sLeft}" height="84" fill="#ffe0e5" opacity="0.6" stroke="#b33b4a" stroke-width="${sw}" stroke-dasharray="3 3"/>`;
                }
            });
        }

        if (state.scanFrame >= visStart && state.scanFrame <= visEnd) {
            const markerX = x(state.scanFrame);
            html += `<line x1="${markerX}" x2="${markerX}" y1="0" y2="${overview ? h : 94}" stroke="#99630b" stroke-width="2"/>`;
        }

        if (!overview) {
            const curVisible = state.cursor >= visStart && state.cursor <= visEnd;
            const curX = curVisible ? x(state.cursor) : 0;
            const visAttr = curVisible ? '' : ' visibility="hidden"';
            html += `<line id="sl-wave-cursor" x1="${curX}" x2="${curX}" y1="0" y2="94" stroke="var(--fg)" stroke-width="1.5"${visAttr}/>`;
        }

        svg.innerHTML = html;
        if (overview) {
            overviewBaseState = {
                w,
                start,
                end,
                a: state.a,
                b: state.b,
                scanFrame: state.scanFrame,
                summary: state.overviewSummary,
                summaryLen: state.overviewSummary.length,
            };
        }
    }

    function syncStatusLineWrap() {
        const line = document.querySelector('.sl-status-line');
        const label = document.getElementById('sl-record-label');
        const total = document.getElementById('sl-total-wrap');
        if (!line || !label || !total) return false;
        const fontSize = document.documentElement.style.getPropertyValue('--font-size-no-units');
        const key = JSON.stringify([line.clientWidth, fontSize, label.textContent, total.textContent]);
        if (key === lastStatusWrapKey) return false;
        const wasWrapped = line.classList.contains('sl-status-wrapped');
        line.classList.remove('sl-status-wrapped');
        const measured = label.offsetHeight > 0 && total.offsetHeight > 0;
        const wrapped = measured && total.offsetTop > label.offsetTop + 2;
        if (wrapped) line.classList.add('sl-status-wrapped');
        lastStatusWrapKey = measured ? key : '';
        return wrapped !== wasWrapped;
    }

    function renderStatus(skipWrap) {
        const captureStopped = state.reason === 'capture_stopped';
        const stopped = captureStopped || state.recording === false;
        const limited = !captureStopped && state.limit;
        let layoutChanged = false;

        const recLabel = document.getElementById('sl-record-label');
        if (recLabel) {
            recLabel.textContent = stopped ?
                labelOf('audio_editor_recording_stopped', 'Recording stopped') :
                limited ?
                    labelOf('audio_editor_limit_reached', 'Limit reached') :
                    labelOf('audio_editor_recording_active', 'Recording continues');
        }

        const recDot = document.querySelector('.sl-inline-dot');
        if (recDot) recDot.style.opacity = stopped ? '0.25' : limited ? '0.45' : '1';

        const remainingEl = document.getElementById('sl-remaining');
        if (remainingEl) {
            const nextRemHidden = stopped || limited;
            if (remainingEl.hidden !== nextRemHidden) layoutChanged = true;
            remainingEl.hidden = nextRemHidden;
            if (nextRemHidden) {
                remainingEl.textContent = limited ?
                    labelOf('audio_editor_limit_reached', 'Limit reached') :
                    labelOf('audio_editor_recording_stopped', 'Recording stopped');
            } else {
                remainingEl.textContent = labelOf('audio_editor_remaining', 'Allowance: %1$s')
                    .replace('%1$s', formatTime(state.remainingMillis / 1000));
            }
        }

        const newEl = document.getElementById('sl-new');
        const newFormatted = formatTime(state.newFrames / state.sampleRate);
        if (newEl) {
            newEl.textContent = labelOf('audio_editor_new_sound', 'New sound: %1$s')
                .replace('%1$s', newFormatted);
        }

        const newDelta = document.getElementById('sl-new-delta');
        if (newDelta) {
            newDelta.textContent = state.newFrames > 0
                ? `+${formatTime(Math.max(1, Math.ceil(state.newFrames / state.sampleRate)))}`
                : '';
        }

        const refreshRow = document.getElementById('sl-refresh-row') || document.querySelector('.sl-refresh-row');
        if (refreshRow) {
            const nextRefreshHidden = !(state.newFrames > 0);
            if (refreshRow.hidden !== nextRefreshHidden) layoutChanged = true;
            refreshRow.hidden = nextRefreshHidden;
        }
        if (!skipWrap && syncStatusLineWrap()) layoutChanged = true;
        return layoutChanged;
    }

    function render() {
        if (!editor || !state.isOpen) return;

        if (revealAppendedTail && !state.collapsed && !awaitingHostResize && !activeHandleDrag && !activeHold && !isWaveInteracting()) {
            revealAppendedTail = false;
            const map = zoomToInterval(state.view, state.sourceEnd, 1);
            state.view = viewForAnchorAt(state.sourceEnd, map.w, map);
        }

        checkDirty();
        const editKey = JSON.stringify([Math.round(state.a), Math.round(state.b), normalizedCuts().map(c => c.map(Math.round))]);
        const deferEdit = (activeHandleDrag && activeHandleDrag.snapshot) || (activeHold && activeHold.kind === 'nudge');
        if (editKey !== lastSentEdit && editable() && !deferEdit) {
            if (send('edit')) {
                lastSentEdit = editKey;
                state.playing = false;
            }
        }
        const preMap = buildTimelineMap();
        state.width = boundedLinearWidth(state.width || preMap.span, preMap);
        state.view = boundedView(state.view, preMap);
        requestWaveform();

        const map = buildTimelineMap();
        const viewWx = viewWorldX(map);
        const visStart = state.view;
        const visEnd = xToFrame(map.w, map, viewWx);

        editor.classList.toggle('sl-expanded', state.expanded);
        applyHostBoundsClasses();
        editor.hidden = state.collapsed;
        if (pill) pill.hidden = !state.collapsed;
        document.documentElement.dataset.editorCollapsed = state.collapsed ? 'true' : 'false';

        const expandBtn = document.getElementById('sl-action-expand');
        if (expandBtn) {
            expandBtn.setAttribute('aria-label', state.expanded ?
                labelOf('audio_editor_compact', 'Collapse to popup width') :
                labelOf('audio_editor_expand', 'Expand editor'));
        }

        renderStatus(true);

        const totalWrap = document.getElementById('sl-total-wrap');
        const retainedFrames = Math.max(0, (state.sourceEnd !== undefined ? state.sourceEnd : state.totalFrames) - (state.sourceStart || 0));
        const formattedTotal = formatTime(retainedFrames / state.sampleRate);
        if (totalWrap) {
            const nextTotalHtml = escapeHtml(labelOf('audio_editor_retained', 'Retained: %1$s'))
                .replace('%1$s', `<span id="sl-total">${escapeHtml(formattedTotal)}</span>`);
            if (nextTotalHtml !== lastTotalHtml) {
                totalWrap.innerHTML = nextTotalHtml;
                lastTotalHtml = nextTotalHtml;
            }
        } else {
            const totalEl = document.getElementById('sl-total');
            if (totalEl && totalEl.textContent !== formattedTotal) totalEl.textContent = formattedTotal;
        }
        syncStatusLineWrap();

        const decimals = precisionDecimals();
        const startEl = document.getElementById('sl-start-label');
        if (startEl) startEl.textContent = relativePreciseTime(state.a, decimals);

        const endEl = document.getElementById('sl-end-label');
        if (endEl) endEl.textContent = relativePreciseTime(state.b, decimals);

        const lengthEl = document.getElementById('sl-length-label');
        if (lengthEl) lengthEl.textContent = formatPreciseTime(exportedLengthSeconds(), decimals);

        const speedBtn = document.getElementById('sl-action-speed');
        const speedLabel = document.getElementById('sl-speed-label');
        const formattedSpeed = formatSpeed(state.speed);
        if (speedLabel) speedLabel.textContent = formattedSpeed;
        if (speedBtn) {
            const speedTitle = labelOf('audio_editor_speed', 'Playback speed');
            speedBtn.setAttribute('aria-label', `${speedTitle}: ${formattedSpeed}`);
        }

        const leftTimeEl = document.getElementById('sl-left-time');
        if (leftTimeEl) leftTimeEl.textContent = relativeTime(visStart);

        const rightTimeEl = document.getElementById('sl-right-time');
        if (rightTimeEl) rightTimeEl.textContent = relativeTime(visEnd);

        const playLabel = document.getElementById('sl-play-label');
        if (playLabel) {
            playLabel.textContent = state.playing ?
                labelOf('audio_editor_pause', 'Pause') :
                labelOf('audio_editor_listen', 'Listen');
        }

        const modeResult = document.getElementById('sl-mode-result');
        if (modeResult) modeResult.setAttribute('aria-pressed', String(state.mode === 'result'));

        const modeOriginal = document.getElementById('sl-mode-original');
        if (modeOriginal) modeOriginal.setAttribute('aria-pressed', String(state.mode === 'original'));

        updateUndoButton();

        // Boundaries
        const startHandle = document.getElementById('sl-start');
        if (startHandle) {
            const startPx = frameToX(state.a, map, viewWx);
            const inView = state.a >= visStart - 1 && state.a <= visEnd + 1 && startPx >= -1 && startPx <= map.w + 1;
            startHandle.hidden = !inView;
            if (inView) {
                startHandle.style.left = clamp((startPx / map.w) * 100, 0, 100) + '%';
            }
        }

        const endHandle = document.getElementById('sl-end');
        if (endHandle) {
            const endPx = frameToX(state.b, map, viewWx);
            const inView = state.b >= visStart - 1 && state.b <= visEnd + 1 && endPx >= -1 && endPx <= map.w + 1;
            endHandle.hidden = !inView;
            if (inView) {
                endHandle.style.left = clamp((endPx / map.w) * 100, 0, 100) + '%';
            }
        }

        // Playhead
        const playhead = document.getElementById('sl-playhead');
        if (playhead) {
            const curPx = frameToX(state.cursor, map, viewWx);
            const inView = curPx >= -1 && curPx <= map.w + 1;
            playhead.hidden = !inView;
            playhead.min = 0;
            playhead.max = map.w;
            playhead.value = clamp(curPx, 0, map.w);
        }

        // Interactive seams for collapsed cuts
        const seamsContainer = document.getElementById('sl-cut-seams');
        if (seamsContainer) {
            const seamHtml = [];
            for (const seg of map.segments) {
                if (seg.type !== 'seam' || seg.cutIndex < 0) continue;
                const sLeft = frameToX(seg.start, map, viewWx);
                const sRight = frameToX(seg.end, map, viewWx);
                if (sRight <= 0 || sLeft >= map.w) continue;
                const cl = Math.max(0, sLeft);
                const cr = Math.min(map.w, sRight);
                const wPx = Math.max(1, cr - cl);
                const editLabel = escapeHtml(labelOf('audio_editor_select_cut', 'Edit cut %1$d').replace('%1$d', String(seg.cutIndex + 1)));
                seamHtml.push(
                    `<button type="button" class="sl-cut-seam" data-edit-cut="${seg.cutIndex}" style="left:${cl.toFixed(1)}px;width:${wPx.toFixed(1)}px" aria-label="${editLabel}">` +
                    `<svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true"><path d="M5 3L2 8l3 5M11 3l3 5-3 5" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg>` +
                    `</button>`
                );
            }
            const markup = seamHtml.join('');
            if (markup !== seamMarkup) {
                seamsContainer.innerHTML = markup;
                seamMarkup = markup;
            }
        }

        // Cut / draft handles
        const cutHandles = document.getElementById('sl-cut-handles');
        if (cutHandles) {
            const hasActiveSuggestion = state.suggestions.length > 0 && state.activeSuggestion >= 0 && state.suggestions[state.activeSuggestion];
            const activeTarget = hasActiveSuggestion
                ? state.suggestions[state.activeSuggestion]
                : (state.activeCut >= 0 ? state.cuts[state.activeCut] : null);
            if (!activeTarget || activeTarget[1] <= state.a || activeTarget[0] >= state.b) {
                cutHandles.innerHTML = '';
            } else {
                if (!cutHandles.childElementCount) {
                    cutHandles.innerHTML =
                        '<button type="button" class="sl-cut-edge" data-cut-edge="0">❮</button>' +
                        '<button type="button" class="sl-cut-edge" data-cut-edge="1">❯</button>';
                }
                const leftBtn = cutHandles.children[0];
                const rightBtn = cutHandles.children[1];
                leftBtn.classList.toggle('sl-suggestion-edge', Boolean(hasActiveSuggestion));
                rightBtn.classList.toggle('sl-suggestion-edge', Boolean(hasActiveSuggestion));
                leftBtn.setAttribute('aria-label', labelOf('audio_editor_cut_edge_start', 'Start of selected cut'));
                rightBtn.setAttribute('aria-label', labelOf('audio_editor_cut_edge_end', 'End of selected cut'));
                const leftPx = frameToX(activeTarget[0], map, viewWx);
                const rightPx = frameToX(activeTarget[1], map, viewWx);
                const leftInView = activeTarget[0] >= state.a && activeTarget[0] < state.b && leftPx >= -1 && leftPx <= map.w + 1;
                const rightInView = activeTarget[1] > state.a && activeTarget[1] <= state.b && rightPx >= -1 && rightPx <= map.w + 1;
                leftBtn.hidden = !leftInView;
                rightBtn.hidden = !rightInView;
                if (leftInView) leftBtn.style.left = clamp((leftPx / map.w) * 100, 0, 100) + '%';
                if (rightInView) rightBtn.style.left = clamp((rightPx / map.w) * 100, 0, 100) + '%';
            }
        }

        // Cut chips
        const cutsContainer = document.getElementById('sl-cuts');
        if (cutsContainer) {
            const nextCutsHtml = state.cuts.map((c, i) => {
                const selectLabel = escapeHtml(labelOf('audio_editor_select_cut', 'Edit cut %1$d').replace('%1$d', String(i + 1)));
                const removeLabel = escapeHtml(labelOf('audio_editor_remove_cut', 'Restore excluded section'));
                const activeClass = i === state.activeCut && state.activeSuggestion < 0 ? ' sl-active-cut' : '';
                return `<span class="sl-cut-chip${activeClass}">` +
                    `<button type="button" data-select-cut="${i}" aria-label="${selectLabel}">${relativePreciseTime(c[0], decimals)} — ${relativePreciseTime(c[1], decimals)}</button>` +
                    `<button type="button" data-remove-cut="${i}" aria-label="${removeLabel}">×</button>` +
                    `</span>`;
            }).join('');
            if (nextCutsHtml !== lastCutsHtml) {
                cutsContainer.innerHTML = nextCutsHtml;
                lastCutsHtml = nextCutsHtml;
            }
        }

        renderNudgePanel();

        // Suggestions / active cut finish bar
        const suggestionsBox = document.getElementById('sl-suggestions');
        const suggestionLabel = document.getElementById('sl-suggestion-label');
        const rejectBtn = document.getElementById('sl-action-reject-silence');
        if (suggestionsBox && suggestionLabel) {
            const editingAppliedCut = state.suggestions.length === 0 && state.activeCut >= 0 && Boolean(state.cuts[state.activeCut]);
            suggestionsBox.hidden = state.suggestions.length === 0 && !editingAppliedCut;
            if (state.suggestions.length > 0) {
                if (rejectBtn) rejectBtn.hidden = false;
                suggestionLabel.textContent = suggestionOrigin !== 'silence'
                    ? labelOf('audio_editor_cut_draft', 'Cut ranges: %1$d').replace('%1$d', state.suggestions.length)
                    : labelOf('audio_editor_found_pauses', 'Found %1$d pauses').replace('%1$d', state.suggestions.length);
            } else if (editingAppliedCut) {
                if (rejectBtn) rejectBtn.hidden = true;
                suggestionLabel.textContent = labelOf('audio_editor_select_cut', 'Edit cut %1$d').replace('%1$d', String(state.activeCut + 1));
            }
        }

        const overviewSvg = document.getElementById('sl-overview');
        if (overviewSvg) drawWave(overviewSvg, true);

        const waveSvg = document.getElementById('sl-wave');
        if (waveSvg) drawWave(waveSvg, false);

        updateScrollbar();
        reportPreferredSize();
        if (scrollbarFrame === null) {
            scrollbarFrame = requestAnimationFrame(() => {
                scrollbarFrame = null;
                updateScrollbar();
            });
        }
    }

    function labelOf(key, fallback) {
        return (state.labels && state.labels[key]) || fallback;
    }

    function focusIntervalPreservingZoom(start, end) {
        const map = buildTimelineMap();
        const viewWx = viewWorldX(map);
        const targetStart = Math.max(state.a, start);
        const targetEnd = Math.min(state.b, end);
        const checkStart = targetEnd > targetStart ? targetStart : start;
        const checkEnd = targetEnd > targetStart ? targetEnd : end;
        const leftPx = frameToX(checkStart, map, viewWx);
        const rightPx = frameToX(checkEnd, map, viewWx);
        if (leftPx >= -0.5 && rightPx <= map.w + 0.5) return;
        const intWidthPx = frameToWorldX(checkEnd, map) - frameToWorldX(checkStart, map);
        if (intWidthPx <= map.w) {
            state.view = viewForAnchorAt((checkStart + checkEnd) / 2, map.w / 2, map);
        } else {
            state.view = viewForAnchorAt(checkStart, map.w * 0.1, map);
        }
    }

    function isCutInSelection(c) {
        return Boolean(c && c[1] > state.a && c[0] < state.b);
    }

    function activeNudgeTarget() {
        if (state.suggestions.length > 0 && state.activeSuggestion >= 0 && state.suggestions[state.activeSuggestion]) {
            return { kind: 'suggestion', index: state.activeSuggestion, range: state.suggestions[state.activeSuggestion] };
        }
        if (state.activeCut >= 0 && isCutInSelection(state.cuts[state.activeCut])) {
            return { kind: 'cut', index: state.activeCut, range: state.cuts[state.activeCut] };
        }
        return { kind: 'clip', index: -1, range: [state.a, state.b] };
    }

    function nudgeTargetLabel(kind, index) {
        if (kind === 'cut') {
            return labelOf('audio_editor_target_cut', 'Cut %1$d').replace('%1$d', String(index + 1));
        }
        if (kind === 'suggestion') {
            return labelOf('audio_editor_target_draft', 'Draft %1$d').replace('%1$d', String(index + 1));
        }
        return labelOf('audio_editor_target_clip', 'Clip');
    }

    function renderNudgePanel() {
        const toggleBtn = document.getElementById('sl-action-fine-tune');
        if (toggleBtn) toggleBtn.setAttribute('aria-expanded', String(state.fineControlsOpen));

        const panel = document.getElementById('sl-nudge-panel');
        if (!panel) return;
        panel.hidden = !state.fineControlsOpen;
        if (!state.fineControlsOpen) closeTargetMenu(false);

        const target = activeNudgeTarget();
        const isCutTarget = target.kind !== 'clip';
        panel.classList.toggle('sl-nudge-cut-target', isCutTarget);

        const hasTargets = state.cuts.some(isCutInSelection) || state.suggestions.length > 0;
        const targetBtn = document.getElementById('sl-nudge-target');
        const targetLabel = document.getElementById('sl-nudge-target-label');
        const stepCaption = document.getElementById('sl-nudge-step-caption');
        if (targetBtn) targetBtn.hidden = !hasTargets;
        if (stepCaption) stepCaption.hidden = hasTargets;
        if (targetLabel) targetLabel.textContent = nudgeTargetLabel(target.kind, target.index);

        const stepVal = document.getElementById('sl-step-value');
        if (stepVal) stepVal.textContent = formatStepValue(state.nudgeStepMillis);

        const busy = ['exporting', 'opening'].includes(state.phase);
        const stepIdx = NUDGE_STEPS_MS.indexOf(resolveNudgeStep(state.nudgeStepMillis));
        const decBtn = document.getElementById('sl-step-dec');
        const incBtn = document.getElementById('sl-step-inc');
        if (decBtn) decBtn.disabled = busy || stepIdx <= 0;
        if (incBtn) incBtn.disabled = busy || stepIdx >= NUDGE_STEPS_MS.length - 1;

        const autoBtn = document.getElementById('sl-action-auto-preview');
        if (autoBtn) autoBtn.setAttribute('aria-pressed', String(state.autoPreview));
    }

    function ensureFrameVisiblePreservingZoom(frame) {
        const map = buildTimelineMap();
        const viewWx = viewWorldX(map);
        const px = frameToX(frame, map, viewWx);
        const margin = map.w * 0.08;
        if (px < margin) {
            state.view = viewForAnchorAt(frame, margin, map);
        } else if (px > map.w - margin) {
            state.view = viewForAnchorAt(frame, map.w - margin, map);
        }
    }

    function zoomToInterval(start, end, viewportFraction) {
        const w = waveWidthPx();
        const baseMap = buildTimelineMap(w);
        const desiredPx = viewportFraction * w;
        const spanPxFor = effWidth => {
            const m = buildTimelineMap(w, effWidth);
            return frameToWorldX(end, m) - frameToWorldX(start, m);
        };
        let chosenEff;
        if (spanPxFor(baseMap.minWidth) <= desiredPx) {
            chosenEff = baseMap.minWidth;
        } else if (spanPxFor(baseMap.maxWidth) >= desiredPx) {
            chosenEff = baseMap.maxWidth;
        } else {
            let lo = baseMap.minWidth;
            let hi = baseMap.maxWidth;
            for (let i = 0; i < 32; i++) {
                const mid = (lo + hi) / 2;
                if (spanPxFor(mid) > desiredPx) lo = mid;
                else hi = mid;
            }
            chosenEff = (lo + hi) / 2;
        }
        const isFull = chosenEff >= baseMap.maxWidth - 0.5;
        state.width = isFull ? baseMap.span : clamp(chosenEff, baseMap.minLinearWidth, baseMap.span);
        return buildTimelineMap(w);
    }

    function fitActiveTargetToView() {
        if (!state.isOpen) return;
        const target = activeNudgeTarget();
        let tStart = state.a;
        let tEnd = state.b;
        if (target.kind !== 'clip' && target.range) {
            const cs = Math.max(state.a, target.range[0]);
            const ce = Math.min(state.b, target.range[1]);
            if (ce > cs) {
                tStart = cs;
                tEnd = ce;
            }
        }
        if (tEnd <= tStart) return;
        const finalMap = zoomToInterval(tStart, tEnd, 0.80);
        const targetCenterWx = (frameToWorldX(tStart, finalMap) + frameToWorldX(tEnd, finalMap)) / 2;
        const targetViewWx = clamp(targetCenterWx - finalMap.w / 2, 0, Math.max(0, finalMap.worldTotal - finalMap.w));
        state.view = worldXToFrame(targetViewWx, finalMap);
        render();
    }

    function closeTargetMenu(restoreFocusToButton = false) {
        const menu = document.getElementById('sl-target-menu');
        const backdrop = document.getElementById('sl-target-backdrop');
        const btn = document.getElementById('sl-nudge-target');
        if (menu) menu.hidden = true;
        if (backdrop) backdrop.hidden = true;
        if (btn) btn.setAttribute('aria-expanded', 'false');
        if (restoreFocusToButton && btn && btn.isConnected && !btn.disabled && !btn.hidden) btn.focus();
    }

    function selectNudgeTarget(kind, index) {
        closeTargetMenu(true);
        cancelAutoPreview();
        if (kind === 'clip') {
            state.activeCut = -1;
            state.activeSuggestion = -1;
            render();
        } else if (kind === 'cut' && state.cuts[index]) {
            focusCut(index);
            render();
        } else if (kind === 'suggestion' && state.suggestions[index]) {
            state.activeCut = -1;
            state.activeSuggestion = index;
            const s = state.suggestions[index];
            focusIntervalPreservingZoom(s[0], s[1]);
            render();
        }
    }

    function openTargetMenu() {
        const menu = document.getElementById('sl-target-menu');
        const backdrop = document.getElementById('sl-target-backdrop');
        const btn = document.getElementById('sl-nudge-target');
        if (!editor || !menu || !btn || btn.disabled || btn.hidden || !editable()) return;
        closeSpeedMenu(false);
        hideTooltip();
        const current = activeNudgeTarget();
        const options = [{ kind: 'clip', index: -1, cut: false }];
        state.cuts.forEach((c, idx) => {
            if (isCutInSelection(c)) options.push({ kind: 'cut', index: idx, cut: true });
        });
        state.suggestions.forEach((_, idx) => options.push({ kind: 'suggestion', index: idx, cut: true }));
        const check = '<svg class="sl-speed-check" viewBox="0 0 24 24" width="14" height="14" aria-hidden="true"><polyline points="20 6 9 17 4 12" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/></svg>';
        menu.innerHTML = options.map(opt => {
            const selected = current.kind === opt.kind && current.index === opt.index;
            const cutCls = opt.cut ? ' sl-target-option-cut' : '';
            const label = escapeHtml(nudgeTargetLabel(opt.kind, opt.index));
            return `<button type="button" class="sl-speed-option${cutCls}" role="option" data-target-kind="${opt.kind}" data-target-index="${opt.index}" aria-selected="${selected}"><span>${label}</span>${check}</button>`;
        }).join('');
        menu.style.left = '0px';
        menu.style.top = '0px';
        menu.style.maxHeight = '';
        if (backdrop) backdrop.hidden = false;
        menu.hidden = false;
        btn.setAttribute('aria-expanded', 'true');

        const editorRect = editor.getBoundingClientRect();
        const btnRect = btn.getBoundingClientRect();
        if (editorRect.width > 0 && editorRect.height > 0) {
            const spaceAbove = Math.max(0, btnRect.top - editorRect.top - 10);
            const spaceBelow = Math.max(0, editorRect.bottom - btnRect.bottom - 10);
            const placeAbove = spaceBelow < 120 && spaceAbove > spaceBelow;
            const availableVertical = placeAbove ? spaceAbove : spaceBelow;
            menu.style.maxHeight = Math.max(80, Math.min(260, Math.floor(availableVertical))) + 'px';
            const menuWidth = menu.offsetWidth || 132;
            const menuHeight = menu.offsetHeight || 120;
            const isRtl = editor.dir === 'rtl';
            const desiredLeft = isRtl
                ? (btnRect.right - editorRect.left - menuWidth)
                : (btnRect.left - editorRect.left);
            const left = clamp(desiredLeft, 6, Math.max(6, editorRect.width - menuWidth - 6));
            const desiredTop = placeAbove
                ? (btnRect.top - editorRect.top - menuHeight - 4)
                : (btnRect.bottom - editorRect.top + 4);
            const top = clamp(desiredTop, 6, Math.max(6, editorRect.height - menuHeight - 6));
            menu.style.left = Math.round(left) + 'px';
            menu.style.top = Math.round(top) + 'px';
        }
        const selectedOption = menu.querySelector('[aria-selected="true"]') || menu.querySelector('[data-target-kind]');
        if (selectedOption) {
            if (typeof selectedOption.scrollIntoView === 'function') {
                selectedOption.scrollIntoView({ block: 'nearest' });
            }
            selectedOption.focus();
        }
    }

    function applyStepDelta(delta) {
        const idx = NUDGE_STEPS_MS.indexOf(resolveNudgeStep(state.nudgeStepMillis));
        const nextIdx = clamp(idx + delta, 0, NUDGE_STEPS_MS.length - 1);
        if (nextIdx === idx) return false;
        state.nudgeStepMillis = NUDGE_STEPS_MS[nextIdx];
        render();
        return true;
    }

    function applyNudgeStep(edge, dir, lockedTarget = null) {
        if (!editable()) return null;
        let target;
        if (lockedTarget) {
            if (lockedTarget.kind === 'clip') {
                target = { kind: 'clip', index: -1, range: [state.a, state.b] };
            } else if (lockedTarget.kind === 'cut') {
                const c = state.cuts[lockedTarget.index];
                if (!isCutInSelection(c)) return null;
                target = { kind: 'cut', index: lockedTarget.index, range: c };
            } else {
                const s = state.suggestions[lockedTarget.index];
                if (!s) return null;
                target = { kind: 'suggestion', index: lockedTarget.index, range: s };
            }
        } else {
            target = activeNudgeTarget();
        }
        const stepFrames = Math.max(1, Math.round((state.nudgeStepMillis / 1000) * (state.sampleRate || 48000)));
        const delta = dir * stepFrames;
        if (target.kind === 'clip') {
            const key = edge === 'start' ? 'a' : 'b';
            const before = Math.round(state[key]);
            moveBoundary(key, state[key] + delta);
            const after = Math.round(state[key]);
            if (after === before) return null;
            ensureFrameVisiblePreservingZoom(state[key]);
            return { targetKind: 'clip', edge, movedFrame: state[key] };
        }
        const pair = target.range;
        if (!pair) return null;
        if (target.kind === 'cut' && !isCutInSelection(pair)) return null;
        const edgeIdx = edge === 'start' ? 0 : 1;
        const intA = Math.round(state.a);
        const intB = Math.round(state.b);
        const visibleBefore = edgeIdx === 0 ? Math.max(Math.round(pair[0]), intA) : Math.min(Math.round(pair[1]), intB);
        const nextVal = edgeIdx === 0
            ? clamp(Math.round(visibleBefore + delta), intA, Math.min(Math.round(pair[1]), intB) - 1)
            : clamp(Math.round(visibleBefore + delta), Math.max(Math.round(pair[0]), intA) + 1, intB);
        if (nextVal === visibleBefore) return null;
        pair[edgeIdx] = nextVal;
        ensureFrameVisiblePreservingZoom(pair[edgeIdx]);
        return { targetKind: target.kind, edge, movedFrame: pair[edgeIdx] };
    }

    function focusCut(i) {
        state.activeSuggestion = -1;
        const previousMap = buildTimelineMap();
        state.activeCut = i;
        const c = state.cuts[i];
        if (!c) return;
        if (state.width >= previousMap.span - 0.5 && buildTimelineMap().maxWidth > previousMap.effWidth) {
            state.width = boundedLinearWidth(previousMap.effWidth);
        }
        focusIntervalPreservingZoom(c[0], c[1]);
    }

    function closeSpeedMenu(restoreFocusToButton = false) {
        const menu = document.getElementById('sl-speed-menu');
        const backdrop = document.getElementById('sl-speed-backdrop');
        const btn = document.getElementById('sl-action-speed');
        if (menu) menu.hidden = true;
        if (backdrop) backdrop.hidden = true;
        if (btn) btn.setAttribute('aria-expanded', 'false');
        if (restoreFocusToButton && btn && btn.isConnected && !btn.disabled) btn.focus();
    }

    function selectSpeed(nextSpeed) {
        const resolved = resolveSpeed(nextSpeed);
        closeSpeedMenu(true);
        cancelAutoPreview();
        if (Math.abs(resolved - state.speed) < 0.001) return;
        const previous = state.speed;
        state.speed = resolved;
        const sent = send('speed', { restartPreview: state.playing && state.mode === 'result' });
        if (!sent) {
            state.speed = previous;
            return;
        }
        render();
    }

    function openSpeedMenu() {
        const menu = document.getElementById('sl-speed-menu');
        const backdrop = document.getElementById('sl-speed-backdrop');
        const btn = document.getElementById('sl-action-speed');
        if (!editor || !menu || !btn || btn.disabled || !editable()) return;
        closeTargetMenu(false);
        hideTooltip();
        menu.innerHTML = SPEEDS.map(s => {
            const selected = Math.abs(s - state.speed) < 0.001;
            const check = '<svg class="sl-speed-check" viewBox="0 0 24 24" width="14" height="14" aria-hidden="true"><polyline points="20 6 9 17 4 12" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/></svg>';
            return `<button type="button" class="sl-speed-option" role="option" data-speed="${s}" aria-selected="${selected}"><span>${formatSpeed(s)}</span>${check}</button>`;
        }).join('');
        menu.style.left = '0px';
        menu.style.top = '0px';
        menu.style.maxHeight = '';
        if (backdrop) backdrop.hidden = false;
        menu.hidden = false;
        btn.setAttribute('aria-expanded', 'true');

        const editorRect = editor.getBoundingClientRect();
        const btnRect = btn.getBoundingClientRect();
        if (editorRect.width > 0 && editorRect.height > 0) {
            const spaceAbove = Math.max(0, btnRect.top - editorRect.top - 10);
            const spaceBelow = Math.max(0, editorRect.bottom - btnRect.bottom - 10);
            const placeAbove = spaceAbove >= 140 || spaceAbove >= spaceBelow;
            const availableVertical = placeAbove ? spaceAbove : spaceBelow;
            menu.style.maxHeight = Math.max(80, Math.min(340, Math.floor(availableVertical))) + 'px';
            const menuWidth = menu.offsetWidth || 96;
            const menuHeight = menu.offsetHeight || 200;
            const isRtl = editor.dir === 'rtl';
            const desiredLeft = isRtl
                ? (btnRect.right - editorRect.left - menuWidth)
                : (btnRect.left - editorRect.left);
            const left = clamp(desiredLeft, 6, Math.max(6, editorRect.width - menuWidth - 6));
            const desiredTop = placeAbove
                ? (btnRect.top - editorRect.top - menuHeight - 4)
                : (btnRect.bottom - editorRect.top + 4);
            const top = clamp(desiredTop, 6, Math.max(6, editorRect.height - menuHeight - 6));
            menu.style.left = Math.round(left) + 'px';
            menu.style.top = Math.round(top) + 'px';
        }
        const selectedOption = menu.querySelector('[aria-selected="true"]') || menu.querySelector('[data-speed]');
        if (selectedOption) {
            if (typeof selectedOption.scrollIntoView === 'function') {
                selectedOption.scrollIntoView({ block: 'nearest' });
            }
            selectedOption.focus();
        }
    }

    function showDialog(title, bodyHtml, buttons, kind = null) {
        closeSpeedMenu(false);
        closeTargetMenu(false);
        finishActiveHold({ commit: true, schedulePreview: false });
        cancelAutoPreview();
        restoreFocus = document.activeElement;
        activeDialogKind = kind;
        dialogTitle.textContent = title;
        dialogBody.innerHTML = bodyHtml;
        dialogActions.innerHTML = '';
        buttons.forEach(btn => {
            const b = document.createElement('button');
            b.type = 'button';
            b.className = 'sl-button ' + (btn.primary ? 'sl-filled' : 'sl-text');
            b.textContent = btn.label;
            b.addEventListener('click', () => {
                closeDialog();
                if (btn.run) btn.run();
            });
            dialogActions.append(b);
        });
        dialogLayer.hidden = false;
        var firstBtn = dialogActions.querySelector('button');
        if (firstBtn) firstBtn.focus();
    }

    function closeDialog() {
        activeDialogKind = null;
        dialogLayer.hidden = true;
        if (restoreFocus && restoreFocus.isConnected) restoreFocus.focus();
    }

    function showSilenceSettings() {
        showDialog(
            labelOf('audio_editor_silence_title', 'Silence search'),
            `<label>${escapeHtml(labelOf('audio_editor_min_pause', 'Minimum pause, s'))}` +
            `<input id="sl-silence-min" type="number" min="0.1" max="30" step="0.1" value="${state.minPauseSeconds}"></label>` +
            `<label>${escapeHtml(labelOf('audio_editor_edge_margin', 'Margin at each edge, ms'))}` +
            `<input id="sl-edge-margin" type="number" min="0" max="2000" step="50" value="${state.edgeMarginMillis}"></label>`,
            [
                { label: labelOf('audio_editor_cancel', 'Cancel') },
                {
                    label: labelOf('audio_editor_save', 'Save'),
                    primary: true,
                    run: () => {
                        const minEl = document.getElementById('sl-silence-min');
                        const edgeEl = document.getElementById('sl-edge-margin');
                        const minValue = minEl ? parseFloat(minEl.value) : NaN;
                        const edgeValue = edgeEl ? parseInt(edgeEl.value, 10) : NaN;
                        const minS = Number.isFinite(minValue) ? minValue : state.minPauseSeconds;
                        const edgeMs = Number.isFinite(edgeValue) ? edgeValue : state.edgeMarginMillis;
                        if (minS < 0.1 || minS > 30 || edgeMs < 0 || edgeMs > 2000) return;
                        if (send('silenceSettings', { minPauseSeconds: minS, edgeMarginMillis: edgeMs })) {
                            state.minPauseSeconds = minS; state.edgeMarginMillis = edgeMs;
                        }
                    }
                }
            ],
            'silence'
        );
    }

    function showInfoDialog() {
        const raw = labelOf(
            'audio_editor_info_body',
            'Audio is recorded continuously into a rolling buffer. When you scan the screen, the recorded clip is locked so ongoing capture does not overwrite it.\n\nThe vertical marker on the waveform marks the scan moment, and timestamps are shown relative to it.\n\nRefresh appends audio captured after the editor opened without changing your selection or cuts. If recording was interrupted, audio before and after the gap is not stitched into one track.',
        );
        const bodyHtml = raw
            .split(/\n{2,}/)
            .map(part => part.trim())
            .filter(Boolean)
            .map(part => `<p>${escapeHtml(part)}</p>`)
            .join('');
        showDialog(
            labelOf('audio_editor_info_title', 'Sentence recording'),
            bodyHtml,
            [{ label: labelOf('audio_editor_understood', 'Got it'), primary: true }],
            'info'
        );
    }

    function confirmDiscard(onConfirm) {
        if (!state.dirty) {
            onConfirm();
            return;
        }
        showDialog(
            labelOf('audio_editor_discard_title', 'Cancel note?'),
            `<p>${escapeHtml(labelOf('audio_editor_discard_message', 'Audio clip changes will be lost.'))}</p>`,
            [
                { label: labelOf('audio_editor_keep_editing', 'Keep editing') },
                { label: labelOf('audio_editor_discard', 'Cancel note'), primary: true, run: onConfirm }
            ],
            'discard'
        );
    }

    function requestCancel(operation) {
        if (!state.isOpen || state.operation !== operation) return;
        finishActiveHold({ commit: true, schedulePreview: false });
        cancelAutoPreview();
        const targetMenu = document.getElementById('sl-target-menu');
        if (targetMenu && !targetMenu.hidden) {
            closeTargetMenu(true);
            return;
        }
        const speedMenu = document.getElementById('sl-speed-menu');
        if (speedMenu && !speedMenu.hidden) {
            closeSpeedMenu(true);
            return;
        }
        if (dialogLayer && !dialogLayer.hidden) {
            const kind = activeDialogKind;
            closeDialog();
            if (kind === 'duplicateKeep') send('cancel');
            return;
        }
        checkDirty();
        if (state.collapsed && state.dirty) {
            state.collapsed = false;
            beginHostResizeWait();
            send('collapse', { collapsed: false });
            render();
        }
        confirmDiscard(() => send('cancel'));
    }

    // Public API
    function open(data) {
        revealAppendedTail = false;
        hideMessage();
        hideTooltip();
        closeSpeedMenu(false);
        closeTargetMenu(false);
        cancelActiveHold();
        cancelAutoPreview();
        resetFitCache();
        suppressClickButton = null;
        clearHandledHoldClick();
        gestureRevision++;
        if (resetWaveWrapTracking) resetWaveWrapTracking();
        state.isOpen = true;
        state.operation = data.operation || null;
        if (editor) editor.dir = data.rtl ? 'rtl' : 'ltr';
        if (pill) pill.dir = data.rtl ? 'rtl' : 'ltr';
        if (dialogLayer) dialogLayer.dir = data.rtl ? 'rtl' : 'ltr';
        lastSentEdit = JSON.stringify([Math.round(data.selection ? data.selection[0] : 0), Math.round(data.selection ? data.selection[1] : 0), data.cuts || []]);
        state.sequence = 0;
        state.previewSequence = 0;
        state.initialSequence = 0;
        state.sourceRevision = data.sourceRevision || 0;
        state.phase = data.phase || 'editing';
        silenceRequestCount = 0;
        state.sampleRate = data.sampleRate || 48000;
        state.scanFrame = data.scanFrame || 0;
        state.totalFrames = data.totalFrames || 0;
        state.sourceStart = data.sourceStart !== undefined ? data.sourceStart : 0;
        state.sourceEnd = data.sourceEnd !== undefined ? data.sourceEnd : state.totalFrames;
        state.a = clamp(data.selection ? data.selection[0] : state.sourceStart, state.sourceStart, state.sourceEnd);
        state.b = clamp(data.selection ? data.selection[1] : state.sourceEnd, state.a, state.sourceEnd);
        state.cuts = (data.cuts || []).map(c => [c[0], c[1]]);
        state.suggestions = [];
        suggestionOrigin = 'silence';
        state.cursor = state.a;
        const span = Math.max(1, state.sourceEnd - state.sourceStart);
        state.width = Math.min(span, Math.max(state.sampleRate * 10, (state.b - state.a) + state.sampleRate * 4));
        state.view = clamp(state.a - state.sampleRate * 2, state.sourceStart, Math.max(state.sourceStart, state.sourceEnd - state.width));
        state.mode = data.mode || 'result';
        state.speed = resolveSpeed(data.speed !== undefined ? data.speed : DEFAULT_SPEED);
        state.fineControlsOpen = Boolean(data.fineControlsOpen);
        state.nudgeStepMillis = resolveNudgeStep(data.nudgeStepMillis !== undefined ? data.nudgeStepMillis : DEFAULT_NUDGE_STEP_MS);
        state.autoPreview = false;
        state.playing = false;
        state.recording = Boolean(data.recording);
        state.expanded = Boolean(data.expanded);
        state.collapsed = false;
        state.limit = Boolean(data.limit);
        state.reason = data.reason || null;
        state.remainingMillis = data.remainingMillis || 0;
        state.newFrames = data.newFrames || 0;
        state.overviewSummary = data.overviewSummary || [];
        state.detailSummary = null;
        if (scrollbarFrame !== null) cancelAnimationFrame(scrollbarFrame);
        scrollbarFrame = null;
        waveformKey = '';
        waveformRequest++;
        lastStatusWrapKey = '';
        lastTotalHtml = null;
        lastCutsHtml = null;
        overviewBaseState = null;
        state.labels = data.labels || {};
        state.minPauseSeconds = Number.isFinite(data.minPauseSeconds) && data.minPauseSeconds > 0 ? data.minPauseSeconds : 1.5;
        state.edgeMarginMillis = Number.isFinite(data.edgeMarginMillis) && data.edgeMarginMillis >= 0 ? data.edgeMarginMillis : 150;
        state.activeCut = -1;
        state.activeSuggestion = -1;

        initialBaseline = {
            a: state.a,
            b: state.b,
            cuts: state.cuts.map(c => c.slice())
        };
        undo.length = 0;
        state.dirty = false;

        const subtitle = document.getElementById('sl-editor-subtitle');
        if (subtitle) {
            subtitle.textContent = data.term ? `${data.term} · ${data.reading || ''}` : '';
        }

        // Hide dictionary card content and any open AI panel
        if (typeof Popup !== 'undefined' && typeof Popup.closeAiPanel === 'function') {
            Popup.closeAiPanel(false);
        }
        const content = document.getElementById('content');
        const header = document.querySelector('.header');
        if (content) content.hidden = true;
        if (header) header.hidden = true;

        activeDialogKind = null;
        if (dialogLayer) dialogLayer.hidden = true;
        if (editor) editor.hidden = false;
        if (pill) pill.hidden = true;

        applyStaticLabels();
        updateBusy();
        render();
        if (state.phase === 'opening' && !data.duplicateKeep) {
            const operation = state.operation;
            requestAnimationFrame(() => {
                if (state.isOpen && state.operation === operation && state.phase === 'opening') send('ready');
            });
        }

        if (data.duplicateKeep) {
            showDialog(
                labelOf('audio_editor_duplicate_keep_title', 'Existing audio kept'),
                `<p>${escapeHtml(labelOf('audio_editor_duplicate_keep_body', 'This note already has sentence audio, which will be kept according to your field update settings.'))}</p>`,
                [
                    {
                        label: labelOf('audio_editor_duplicate_keep_change_settings', 'Change settings'),
                        run: () => {
                            send('settings');
                        }
                    },
                    {
                        label: labelOf('audio_editor_duplicate_keep_continue', 'Continue without audio'),
                        primary: true,
                        run: () => {
                            send('without');
                        }
                    }
                ],
                'duplicateKeep'
            );
        }
    }

    function applyStaticLabels() {
        const setAttr = (id, attr, val) => {
            const el = document.getElementById(id);
            if (el) el.setAttribute(attr, val);
        };
        const setText = (id, val) => {
            const el = document.getElementById(id);
            if (el) el.textContent = val;
        };

        setText('sl-editor-title', labelOf('audio_editor_title', 'Sentence audio'));
        setText('sl-pill-title', labelOf('audio_editor_title', 'Sentence audio'));
        setAttr('sl-action-collapse', 'aria-label', labelOf('audio_editor_collapse', 'Collapse editor'));
        setAttr('sl-action-info', 'aria-label', labelOf('audio_editor_info_title', 'Sentence recording'));
        setText('sl-marker-legend', labelOf('audio_editor_marker_legend', 'Marker — scan'));
        setText('sl-from-scan', labelOf('audio_editor_from_scan', 'From scan'));
        setText('sl-summary-start', labelOf('audio_editor_start', 'Start'));
        setText('sl-summary-end', labelOf('audio_editor_end', 'End'));
        setText('sl-summary-to-card', labelOf('audio_editor_to_card', 'To card'));
        setText('sl-mode-result', labelOf('audio_editor_result', 'Result'));
        setText('sl-mode-original', labelOf('audio_editor_original', 'Original'));
        setAttr('sl-action-zoom-out', 'aria-label', labelOf('audio_editor_zoom_out', 'Zoom out'));
        setAttr('sl-action-zoom-in', 'aria-label', labelOf('audio_editor_zoom_in', 'Zoom in'));
        setAttr('sl-action-fit-selection', 'aria-label', labelOf('audio_editor_fit_selection', 'Focus on selection'));
        setAttr('sl-action-fit-selection', 'data-tooltip', labelOf('audio_editor_fit_selection', 'Focus on selection'));
        setAttr('sl-action-fine-tune', 'aria-label', labelOf('audio_editor_fine_tune', 'Fine-tune boundaries'));
        setAttr('sl-action-fine-tune', 'data-tooltip', labelOf('audio_editor_fine_tune', 'Fine-tune boundaries'));
        setAttr('sl-nudge-target', 'aria-label', labelOf('audio_editor_select_target', 'Boundaries to adjust'));
        setAttr('sl-target-menu', 'aria-label', labelOf('audio_editor_select_target', 'Boundaries to adjust'));
        setText('sl-nudge-step-caption', labelOf('audio_editor_nudge_step', 'Step'));
        setAttr('sl-step-stepper', 'aria-label', labelOf('audio_editor_nudge_step', 'Step'));
        setAttr('sl-step-dec', 'aria-label', labelOf('audio_editor_nudge_step_dec', 'Decrease step'));
        setAttr('sl-step-inc', 'aria-label', labelOf('audio_editor_nudge_step_inc', 'Increase step'));
        setText('sl-auto-preview-label', labelOf('audio_editor_auto_preview', 'Auto'));
        setAttr('sl-action-auto-preview', 'aria-label', labelOf('audio_editor_auto_preview_tip', 'Auto-play after adjusting boundaries'));
        setAttr('sl-action-auto-preview', 'data-tooltip', labelOf('audio_editor_auto_preview_tip', 'Auto-play after adjusting boundaries'));
        setText('sl-nudge-start-name', labelOf('audio_editor_start', 'Start'));
        setText('sl-nudge-end-name', labelOf('audio_editor_end', 'End'));
        setAttr('sl-nudge-start-earlier', 'aria-label', labelOf('audio_editor_nudge_start_earlier', 'Move start earlier'));
        setAttr('sl-nudge-start-later', 'aria-label', labelOf('audio_editor_nudge_start_later', 'Move start later'));
        setAttr('sl-nudge-end-earlier', 'aria-label', labelOf('audio_editor_nudge_end_earlier', 'Move end earlier'));
        setAttr('sl-nudge-end-later', 'aria-label', labelOf('audio_editor_nudge_end_later', 'Move end later'));
        setText('sl-cut-label', labelOf('audio_editor_cut', 'Cut'));
        setText('sl-silence-label', labelOf('audio_editor_find_silence', 'Find silence'));
        setAttr('sl-action-silence-settings', 'aria-label', labelOf('audio_editor_silence_params', 'Silence search settings'));
        setAttr('sl-action-silence-settings', 'data-tooltip', labelOf('audio_editor_silence_params', 'Silence search settings'));
        setAttr('sl-action-speed', 'data-tooltip', labelOf('audio_editor_speed', 'Playback speed'));
        setAttr('sl-speed-menu', 'aria-label', labelOf('audio_editor_speed', 'Playback speed'));
        setAttr('sl-action-undo', 'aria-label', labelOf('audio_editor_undo', 'Undo'));
        setText('sl-action-accept-silence', labelOf('audio_editor_apply', 'Apply'));
        setText('sl-action-reject-silence', labelOf('audio_editor_dismiss', 'Dismiss'));
        setText('sl-refresh-label', labelOf('audio_editor_refresh', 'Refresh'));
        setText('sl-action-cancel', labelOf('audio_editor_cancel', 'Cancel'));
        setText('sl-action-without', labelOf('audio_editor_without', 'Without audio'));
        setText('sl-action-add', labelOf('audio_editor_add', 'Add'));
        setAttr('sl-start', 'aria-label', labelOf('audio_editor_start_handle', 'Start of saved audio'));
        setAttr('sl-end', 'aria-label', labelOf('audio_editor_end_handle', 'End of saved audio'));
    }

    function updateTimeline(data, showAppendedFrames) {
        const previousMap = buildTimelineMap();
        const previousEnd = state.sourceEnd;
        state.totalFrames = data.totalFrames !== undefined ? data.totalFrames : state.totalFrames;
        state.sourceStart = data.sourceStart !== undefined ? data.sourceStart : state.sourceStart;
        state.sourceEnd = data.sourceEnd !== undefined ? data.sourceEnd : state.sourceEnd;
        if (state.sourceEnd > previousMap.end && state.width >= previousMap.span - 0.5) {
            state.width = boundedLinearWidth(previousMap.effWidth, previousMap);
        }
        if (showAppendedFrames && state.sourceEnd > previousEnd) revealAppendedTail = true;
        state.newFrames = data.newFrames !== undefined ? data.newFrames : state.newFrames;
        if (data.limit !== undefined) state.limit = Boolean(data.limit);
        if (data.reason !== undefined) state.reason = data.reason;
        state.remainingMillis = data.remainingMillis !== undefined ? data.remainingMillis : state.remainingMillis;
        state.recording = data.recording !== undefined ? Boolean(data.recording) : state.recording;
        if (data.overviewSummary) {
            state.overviewSummary = data.overviewSummary;
        }
        render();
    }

    function updateCursor(frame) {
        state.cursor = frame;
        const map = buildTimelineMap();
        const viewWx = viewWorldX(map);
        const curPx = frameToX(frame, map, viewWx);
        const playhead = document.getElementById('sl-playhead');
        if (playhead) {
            const inView = curPx >= -1 && curPx <= map.w + 1;
            playhead.hidden = !inView;
            playhead.min = 0;
            playhead.max = map.w;
            playhead.value = clamp(curPx, 0, map.w);
        }
        const waveSvg = document.getElementById('sl-wave');
        if (waveSvg) {
            const cursorLine = waveSvg.querySelector('#sl-wave-cursor');
            if (cursorLine) {
                const visEnd = xToFrame(map.w, map, viewWx);
                const visible = frame >= state.view && frame <= visEnd;
                if (visible) {
                    const xStr = String(curPx);
                    cursorLine.setAttribute('x1', xStr);
                    cursorLine.setAttribute('x2', xStr);
                    cursorLine.removeAttribute('visibility');
                } else {
                    cursorLine.setAttribute('visibility', 'hidden');
                }
            } else {
                drawWave(waveSvg, false);
            }
        }
    }

    function childNaturalWidth(el) {
        if (!el || el.hidden || typeof getComputedStyle !== 'function') return 0;
        const cs = getComputedStyle(el);
        if (cs.display === 'none') return 0;
        const padX = (parseFloat(cs.paddingLeft) || 0) + (parseFloat(cs.paddingRight) || 0) +
            (parseFloat(cs.borderLeftWidth) || 0) + (parseFloat(cs.borderRightWidth) || 0);
        if (el.classList.contains('sl-head-titles')) {
            const titleEl = document.getElementById('sl-editor-title');
            return titleEl ? Math.min(180, Math.max(120, titleEl.scrollWidth || 0)) : 140;
        }
        if (el.classList.contains('sl-status-meta')) {
            const line = el.querySelector('.sl-status-line');
            const sub = document.getElementById('sl-remaining');
            const lineW = line ? rowIntrinsicWidth(line) : 0;
            const subW = sub && !sub.hidden ? sub.getBoundingClientRect().width : 0;
            return Math.max(lineW, subW);
        }
        if (el.classList.contains('sl-nudge-edge-group')) {
            // Two equal-width touch targets + header; avoids ratcheting from flex-grow: 1.
            return 112;
        }
        if (el.classList.contains('sl-silence-tools')) {
            let inner = 0;
            for (const btn of el.children) inner += childNaturalWidth(btn);
            return inner;
        }
        if (el.tagName === 'BUTTON' && el.children.length > 0 && (parseFloat(cs.flexGrow) || 0) > 0) {
            let inner = padX;
            let visibleCount = 0;
            for (const sub of el.children) {
                if (sub.hidden) continue;
                inner += sub.getBoundingClientRect().width;
                visibleCount++;
            }
            if (visibleCount > 1) inner += (visibleCount - 1) * 5;
            return inner;
        }
        return el.getBoundingClientRect().width;
    }

    function rowIntrinsicWidth(row) {
        if (!row || row.hidden || typeof getComputedStyle !== 'function') return 0;
        const rs = getComputedStyle(row);
        if (rs.display === 'none') return 0;
        let sum = (parseFloat(rs.paddingLeft) || 0) + (parseFloat(rs.paddingRight) || 0) +
            Math.max(0, parseFloat(rs.marginLeft) || 0) + Math.max(0, parseFloat(rs.marginRight) || 0);
        let count = 0;
        for (const child of row.children) {
            if (child.hidden || child.classList.contains('sl-status-break')) continue;
            const cs = getComputedStyle(child);
            if (cs.display === 'none') continue;
            const w = childNaturalWidth(child);
            const ml = parseFloat(cs.marginLeft) || 0;
            const mr = parseFloat(cs.marginRight) || 0;
            const horizMargin = child.classList.contains('sl-push')
                ? 12
                : (count > 0 ? Math.max(ml + mr, 6) : Math.max(0, ml + mr));
            sum += w + horizMargin;
            count++;
        }
        return sum;
    }

    function measurePreferredSize() {
        if (!editor || editor.hidden || !state.isOpen || state.collapsed || typeof getComputedStyle !== 'function') return null;
        const card = editor.closest('.card');
        const cardStyle = card ? getComputedStyle(card) : null;
        const borderX = cardStyle ? ((parseFloat(cardStyle.borderLeftWidth) || 0) + (parseFloat(cardStyle.borderRightWidth) || 0)) : 0;
        const borderY = cardStyle ? ((parseFloat(cardStyle.borderTopWidth) || 0) + (parseFloat(cardStyle.borderBottomWidth) || 0)) : 0;

        const content = document.getElementById('sl-editor-content');
        const head = document.getElementById('sl-editor-head');
        const controls = document.querySelector('.sl-controls-row');
        const footer = document.querySelector('.sl-editor-footer');
        if (!content || !head) return null;

        const cs = getComputedStyle(content);
        const contentPadX = (parseFloat(cs.paddingLeft) || 0) + (parseFloat(cs.paddingRight) || 0);
        const contentPadY = (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0);

        let first = null;
        let last = null;
        for (const child of content.children) {
            if (child.hidden || getComputedStyle(child).display === 'none') continue;
            const r = child.getBoundingClientRect();
            if (r.height <= 0) continue;
            if (!first) first = r;
            last = r;
        }
        const bodyInnerHeight = first && last ? (last.bottom - first.top) : 0;
        if (!(bodyInnerHeight > 0)) return null;

        let totalHeight = borderY + head.getBoundingClientRect().height + contentPadY + bodyInnerHeight;
        for (const bar of [controls, footer]) {
            if (bar && !bar.hidden && getComputedStyle(bar).display !== 'none') {
                totalHeight += bar.getBoundingClientRect().height;
            }
        }

        const recordState = document.querySelector('.sl-record-state');
        const editTools = document.querySelector('.sl-edit-tools');
        const rangeBar = document.querySelector('.sl-range-bar');
        const suggestions = document.getElementById('sl-suggestions');
        const nudgePanel = document.getElementById('sl-nudge-panel');
        const nudgeTop = nudgePanel && !nudgePanel.hidden ? nudgePanel.querySelector('.sl-nudge-top') : null;
        const nudgeEdges = nudgePanel && !nudgePanel.hidden ? nudgePanel.querySelector('.sl-nudge-edges') : null;
        const nudgePadX = nudgePanel && !nudgePanel.hidden
            ? ((parseFloat(getComputedStyle(nudgePanel).paddingLeft) || 0) + (parseFloat(getComputedStyle(nudgePanel).paddingRight) || 0) + 2)
            : 0;
        const totalWidth = borderX + Math.max(
            rowIntrinsicWidth(head),
            rowIntrinsicWidth(controls),
            rowIntrinsicWidth(footer),
            recordState ? rowIntrinsicWidth(recordState) + contentPadX : 0,
            rangeBar ? rowIntrinsicWidth(rangeBar) + contentPadX : 0,
            editTools ? rowIntrinsicWidth(editTools) + contentPadX : 0,
            suggestions && !suggestions.hidden ? rowIntrinsicWidth(suggestions) + contentPadX : 0,
            nudgeTop ? rowIntrinsicWidth(nudgeTop) + nudgePadX + contentPadX : 0,
            nudgeEdges ? rowIntrinsicWidth(nudgeEdges) + nudgePadX + contentPadX : 0,
        );
        if (!(totalWidth > 0 && totalHeight > 0)) return null;
        return { width: Math.ceil(totalWidth) + 4, height: Math.ceil(totalHeight) + 2 };
    }

    function reportPreferredSize() {
        if (awaitingHostResize || activeHandleDrag || activeHold || isWaveInteracting()) return;
        if (revealAppendedTail && state.isOpen && !state.collapsed) {
            render();
            return;
        }
        const size = measurePreferredSize();
        if (!size) return;
        if (Math.abs(size.width - lastFitWidth) <= 1 && Math.abs(size.height - lastFitHeight) <= 1) return;
        lastFitWidth = size.width;
        lastFitHeight = size.height;
        send('fit', { generation: hostGeneration, width: size.width, height: size.height });
    }

    function setPlaying(isPlaying) {
        state.playing = isPlaying;
        const playLabel = document.getElementById('sl-play-label');
        if (playLabel) {
            playLabel.textContent = isPlaying ?
                labelOf('audio_editor_pause', 'Pause') :
                labelOf('audio_editor_listen', 'Listen');
        }
    }

    function setSilenceProposals(request, proposals) {
        if (request !== silenceRequestCount) return;
        if (activeHandleDrag && activeHandleDrag.snapshot) return;
        if (activeHold && activeHold.kind === 'nudge') {
            finishActiveHold({ commit: true, schedulePreview: false });
            if (request !== silenceRequestCount) return;
        }
        closeTargetMenu(false);
        suggestionOrigin = 'silence';
        state.suggestions = (proposals || []).map(p => [p[0], p[1]]);
        state.activeSuggestion = state.suggestions.length > 0 ? 0 : -1;
        if (state.suggestions.length > 0) state.activeCut = -1;
        if (state.suggestions.length === 0) {
            showMessage(labelOf('audio_editor_no_silence', 'No confident pauses found in selection.'), true);
        }
        render();
        if (state.suggestions.length > 0) {
            presentCutActions(silenceFromKeyboard ? document.getElementById('sl-action-silence') : null);
        }
    }

    function close() {
        revealAppendedTail = false;
        const announcement = document.getElementById('sl-silence-announcement');
        if (announcement) announcement.textContent = '';
        hideMessage();
        hideTooltip();
        closeSpeedMenu(false);
        closeTargetMenu(false);
        cancelActiveHold();
        clearHandledHoldClick();
        cancelAutoPreview();
        resetFitCache();
        hasHostBounds = false;
        hostGeneration = 0;
        hostMaxWidth = 0;
        hostMaxHeight = 0;
        hostTargetWidth = 0;
        hostTargetHeight = 0;
        if (typeof document !== 'undefined' && document.documentElement) {
            delete document.documentElement.dataset.editorHostBounds;
        }
        if (editor) {
            editor.classList.remove('sl-short-window', 'sl-tiny-window');
            editor.removeAttribute('dir');
        }
        if (pill) pill.removeAttribute('dir');
        if (dialogLayer) dialogLayer.removeAttribute('dir');
        awaitingHostResize = false;
        if (resizeSettleTimeout !== null) clearTimeout(resizeSettleTimeout);
        resizeSettleTimeout = null;
        suppressClickButton = null;
        if (waveformFrame !== null) cancelAnimationFrame(waveformFrame);
        waveformFrame = null;
        if (scrollbarFrame !== null) cancelAnimationFrame(scrollbarFrame);
        scrollbarFrame = null;
        waveformKey = '';
        lastStatusWrapKey = '';
        lastTotalHtml = null;
        lastCutsHtml = null;
        overviewBaseState = null;
        state.detailSummary = null;
        gestureRevision++;
        state.isOpen = false;
        if (resetWaveWrapTracking) resetWaveWrapTracking();
        updateScrollbar();
        if (editor) editor.hidden = true;
        if (pill) pill.hidden = true;
        activeDialogKind = null;
        if (dialogLayer) dialogLayer.hidden = true;
        delete document.documentElement.dataset.editorCollapsed;

        const content = document.getElementById('content');
        const header = document.querySelector('.header');
        if (content) content.hidden = false;
        if (header) header.hidden = false;
    }

    // Attach DOM event listeners once DOM is ready
    function initListeners() {
        // Window dragging by header
        const editorHead = document.getElementById('sl-editor-head');
        if (editorHead) {
            let dragging = false;
            let dragRevision = -1;
            let lastX = 0;
            let lastY = 0;

            editorHead.addEventListener('pointerdown', e => {
                if (e.target.closest('button') || e.target.closest('.sl-toolbar')) return;
                dragging = true;
                dragRevision = gestureRevision;
                lastX = typeof e.screenX === 'number' && e.screenX !== 0 ? e.screenX : (e.clientX || 0);
                lastY = typeof e.screenY === 'number' && e.screenY !== 0 ? e.screenY : (e.clientY || 0);
                if (typeof editorHead.setPointerCapture === 'function') {
                    try { editorHead.setPointerCapture(e.pointerId); } catch (_) {}
                }
            });

            editorHead.addEventListener('pointermove', e => {
                if (!dragging || dragRevision !== gestureRevision || !state.isOpen) return;
                const currentX = typeof e.screenX === 'number' && e.screenX !== 0 ? e.screenX : (e.clientX || 0);
                const currentY = typeof e.screenY === 'number' && e.screenY !== 0 ? e.screenY : (e.clientY || 0);
                const dx = currentX - lastX;
                const dy = currentY - lastY;
                lastX = currentX;
                lastY = currentY;
                if (dx !== 0 || dy !== 0) send('drag', { dx, dy });
            });

            const stopDrag = e => {
                if (!dragging || dragRevision !== gestureRevision || !state.isOpen) return;
                dragging = false;
                if (typeof editorHead.releasePointerCapture === 'function') {
                    try { editorHead.releasePointerCapture(e.pointerId); } catch (_) {}
                }
            };

            editorHead.addEventListener('pointerup', stopDrag);
            editorHead.addEventListener('pointercancel', stopDrag);
            editorHead.addEventListener('lostpointercapture', stopDrag);
        }

        const pill = document.getElementById('sl-editor-pill');
        let suppressPillClick = false;
        let suppressPillClickTimer = null;
        if (pill) {
            let pillDrag = null;
            const PILL_DRAG_SLOP = 6;

            pill.addEventListener('pointerdown', e => {
                if (!state.isOpen || !state.collapsed) return;
                if (suppressPillClickTimer !== null) {
                    clearTimeout(suppressPillClickTimer);
                    suppressPillClickTimer = null;
                }
                suppressPillClick = false;
                const startX = typeof e.screenX === 'number' && e.screenX !== 0 ? e.screenX : (e.clientX || 0);
                const startY = typeof e.screenY === 'number' && e.screenY !== 0 ? e.screenY : (e.clientY || 0);
                pillDrag = {
                    pointerId: e.pointerId,
                    revision: gestureRevision,
                    startX,
                    startY,
                    lastX: startX,
                    lastY: startY,
                    moved: false,
                };
                if (typeof pill.setPointerCapture === 'function') {
                    try { pill.setPointerCapture(e.pointerId); } catch (_) {}
                }
            });

            pill.addEventListener('pointermove', e => {
                if (!pillDrag || pillDrag.pointerId !== e.pointerId || pillDrag.revision !== gestureRevision || !state.isOpen || !state.collapsed) return;
                const currentX = typeof e.screenX === 'number' && e.screenX !== 0 ? e.screenX : (e.clientX || 0);
                const currentY = typeof e.screenY === 'number' && e.screenY !== 0 ? e.screenY : (e.clientY || 0);
                if (!pillDrag.moved) {
                    if (Math.hypot(currentX - pillDrag.startX, currentY - pillDrag.startY) < PILL_DRAG_SLOP) return;
                    pillDrag.moved = true;
                }
                const dx = currentX - pillDrag.lastX;
                const dy = currentY - pillDrag.lastY;
                pillDrag.lastX = currentX;
                pillDrag.lastY = currentY;
                if (dx !== 0 || dy !== 0) send('drag', { dx, dy });
            });

            const stopPillDrag = e => {
                if (!pillDrag || pillDrag.pointerId !== e.pointerId) return;
                const moved = pillDrag.moved;
                pillDrag = null;
                if (typeof pill.releasePointerCapture === 'function') {
                    try { pill.releasePointerCapture(e.pointerId); } catch (_) {}
                }
                if (moved) {
                    suppressPillClick = true;
                    if (suppressPillClickTimer !== null) clearTimeout(suppressPillClickTimer);
                    suppressPillClickTimer = setTimeout(() => {
                        suppressPillClick = false;
                        suppressPillClickTimer = null;
                    }, 120);
                }
            };

            pill.addEventListener('pointerup', stopPillDrag);
            pill.addEventListener('pointercancel', stopPillDrag);
            pill.addEventListener('lostpointercapture', stopPillDrag);
        }

        const waveWrap = document.querySelector('.sl-wave-wrap');
        const waveSvg = document.getElementById('sl-wave');
        const wrapPointers = new Map();
        const points = new Map();
        const MIN_PINCH_DIST_PX = 24;
        let wrapRevision = gestureRevision;
        let pinchState = null;
        let waveGesture = null;
        let overviewDrag = null;
        let sawTouchPinch = false;
        let wasPinchedThisGesture = false;
        let suppressNextSeamClick = false;
        let suppressClickTimer = null;

        isWaveInteracting = () => Boolean(pinchState || waveGesture || overviewDrag);

        function clearSuppressClickTimer() {
            if (suppressClickTimer !== null) {
                clearTimeout(suppressClickTimer);
                suppressClickTimer = null;
            }
        }

        function resetAllWaveTracking() {
            clearSuppressClickTimer();
            cancelHandleDragToPinch();
            wrapRevision = gestureRevision;
            wrapPointers.clear();
            points.clear();
            pinchState = null;
            activeHandleDrag = null;
            waveGesture = null;
            overviewDrag = null;
            sawTouchPinch = false;
            wasPinchedThisGesture = false;
            suppressNextSeamClick = false;
            if (waveWrap) waveWrap.style.touchAction = '';
        }
        resetWaveWrapTracking = resetAllWaveTracking;

        function resetWrapTrackingIfRevisionChanged() {
            if (wrapRevision !== gestureRevision) resetAllWaveTracking();
        }

        function restoreHandleSnapshot(snap, includeCutsAndDrafts) {
            if (!snap) return;
            state.a = snap.a;
            state.b = snap.b;
            if (includeCutsAndDrafts) {
                state.cuts = snap.cuts.map(c => c.slice());
                state.suggestions = snap.suggestions.map(s => s.slice());
                state.activeCut = snap.activeCut;
                state.activeSuggestion = snap.activeSuggestion;
                suggestionOrigin = snap.suggestionOrigin;
            }
        }

        function intervalAnchor(pair) {
            const r0 = Math.round(pair[0]);
            const r1 = Math.round(pair[1]);
            return r1 > r0 ? (r0 + r1) / 2 : r0;
        }

        function cancelHandleDragToPinch() {
            if (!activeHandleDrag) return;
            const d = activeHandleDrag;
            activeHandleDrag = null;
            if (d.kind === 'playhead') {
                state.cursor = d.cursorBefore;
                if (state.playing) send('seek');
            } else if (d.snapshot) {
                restoreHandleSnapshot(d.snapshot, d.kind !== 'boundary');
            }
            if (d.el && typeof d.el.releasePointerCapture === 'function') {
                try { d.el.releasePointerCapture(d.pointerId); } catch (_) {}
            }
            checkDirty();
            if (d.initialUpdate) receive(d.initialUpdate);
        }

        function startPinch(p0, p1, source) {
            if (!state.isOpen || !waveSvg) return;
            finishActiveHold({ commit: true, schedulePreview: false });
            cancelHandleDragToPinch();
            waveGesture = null;
            wasPinchedThisGesture = true;
            suppressNextSeamClick = true;
            clearSuppressClickTimer();
            if (waveWrap) waveWrap.style.touchAction = 'none';
            const r = waveSvg.getBoundingClientRect();
            if (r.width <= 0) return;
            const map = buildTimelineMap(waveWidthPx());
            const viewWx = viewWorldX(map);
            const midPx = clamp(((p0.x + p1.x) / 2) - r.left, 0, r.width);
            const dist = Math.max(MIN_PINCH_DIST_PX, Math.hypot(p0.x - p1.x, p0.y - p1.y));
            const anchorFrame = xToFrame(midPx, map, viewWx);
            pinchState = {
                source,
                startDist: dist,
                startWidth: map.effWidth,
                anchorFrame,
                revision: gestureRevision,
            };
            render();
        }

        function updatePinch(p0, p1) {
            if (!pinchState || pinchState.revision !== gestureRevision || !state.isOpen || !waveSvg) return;
            const r = waveSvg.getBoundingClientRect();
            if (r.width <= 0) return;
            const dist = Math.max(MIN_PINCH_DIST_PX, Math.hypot(p0.x - p1.x, p0.y - p1.y));
            const midPx = clamp(((p0.x + p1.x) / 2) - r.left, 0, r.width);
            const baseMap = buildTimelineMap(waveWidthPx());
            const nextEff = boundedWidth(pinchState.startWidth * (pinchState.startDist / dist), baseMap);
            state.width = nextEff >= baseMap.maxWidth - 0.5
                ? baseMap.span
                : clamp(nextEff, baseMap.minLinearWidth, baseMap.span);
            const newMap = buildTimelineMap(waveWidthPx(), nextEff);
            state.view = viewForAnchorAt(pinchState.anchorFrame, midPx, newMap);
            render();
        }

        function clearWaveWrapGestureIfIdle() {
            if (wrapPointers.size === 0 && !sawTouchPinch) {
                pinchState = null;
                wasPinchedThisGesture = false;
                if (waveWrap) waveWrap.style.touchAction = '';
                if (suppressNextSeamClick) {
                    clearSuppressClickTimer();
                    suppressClickTimer = setTimeout(() => {
                        suppressNextSeamClick = false;
                        suppressClickTimer = null;
                    }, 50);
                }
                if (state.isOpen && !state.collapsed) reportPreferredSize();
            }
        }

        if (waveWrap) {
            const applyTouchPinch = e => {
                const t0 = e.touches[0];
                const t1 = e.touches[1];
                const p0 = { x: t0.clientX, y: t0.clientY };
                const p1 = { x: t1.clientX, y: t1.clientY };
                if (!pinchState) {
                    startPinch(p0, p1, 'touch');
                } else {
                    pinchState.source = 'touch';
                    updatePinch(p0, p1);
                }
            };

            // Capture-phase tracker enforces unconditional 2-finger pinch priority over boundaries, cut handles, and playhead.
            waveWrap.addEventListener('pointerdown', e => {
                resetWrapTrackingIfRevisionChanged();
                if (wrapPointers.size === 0 && !sawTouchPinch) {
                    wasPinchedThisGesture = false;
                }
                wrapPointers.set(e.pointerId, { x: e.clientX, y: e.clientY, pointerType: e.pointerType || '' });
                if (wrapPointers.size >= 2) {
                    cancelHandleDragToPinch();
                    suppressNextSeamClick = true;
                    clearSuppressClickTimer();
                    if (!sawTouchPinch) {
                        const pts = [...wrapPointers.values()];
                        startPinch(pts[0], pts[1], 'pointer');
                    } else {
                        render();
                    }
                }
            }, true);

            waveWrap.addEventListener('pointermove', e => {
                resetWrapTrackingIfRevisionChanged();
                if (!wrapPointers.has(e.pointerId)) return;
                wrapPointers.set(e.pointerId, { x: e.clientX, y: e.clientY, pointerType: e.pointerType || '' });
                if (pinchState && pinchState.source === 'pointer' && wrapPointers.size >= 2) {
                    const pts = [...wrapPointers.values()];
                    updatePinch(pts[0], pts[1]);
                }
            }, true);

            const finishWrapPointer = e => {
                if (e.type === 'pointercancel' && points.delete(e.pointerId) && points.size === 0) {
                    waveGesture = null;
                }
                if (!wrapPointers.has(e.pointerId)) return;
                wrapPointers.delete(e.pointerId);
                if (wrapPointers.size < 2 && pinchState && pinchState.source === 'pointer') {
                    pinchState = null;
                }
                clearWaveWrapGestureIfIdle();
            };
            window.addEventListener('pointerup', finishWrapPointer, true);
            window.addEventListener('pointercancel', finishWrapPointer, true);

            waveWrap.addEventListener('touchstart', e => {
                resetWrapTrackingIfRevisionChanged();
                if (e.touches && e.touches.length >= 2) {
                    if (e.cancelable) e.preventDefault();
                    sawTouchPinch = true;
                    suppressNextSeamClick = true;
                    clearSuppressClickTimer();
                    applyTouchPinch(e);
                }
            }, { passive: false });

            waveWrap.addEventListener('touchmove', e => {
                resetWrapTrackingIfRevisionChanged();
                if (!e.touches) return;
                if (e.touches.length >= 2 || sawTouchPinch) {
                    if (e.cancelable) e.preventDefault();
                }
                if (e.touches.length >= 2) applyTouchPinch(e);
            }, { passive: false });

            const finishWrapTouch = e => {
                const count = e.touches ? e.touches.length : 0;
                if (count < 2 && pinchState && pinchState.source === 'touch') {
                    pinchState = null;
                }
                if (count === 0) {
                    sawTouchPinch = false;
                    // Android WebView may skip pointercancel after preventDefault() on multi-touch, leaving touch IDs stale.
                    for (const [id, ptr] of wrapPointers.entries()) {
                        if (ptr.pointerType !== 'mouse') wrapPointers.delete(id);
                    }
                    for (const [id, ptr] of points.entries()) {
                        if (ptr.pointerType !== 'mouse') points.delete(id);
                    }
                    if (points.size === 0) waveGesture = null;
                    if (activeHandleDrag && activeHandleDrag.pointerType !== 'mouse' && typeof activeHandleDrag.finish === 'function') {
                        activeHandleDrag.finish({
                            type: e.type === 'touchcancel' ? 'pointercancel' : 'pointerup',
                            pointerId: activeHandleDrag.pointerId,
                        });
                    }
                    clearWaveWrapGestureIfIdle();
                }
            };
            waveWrap.addEventListener('touchend', finishWrapTouch);
            waveWrap.addEventListener('touchcancel', finishWrapTouch);
        }

        // Start / End boundary handle dragging
        for (const [id, key] of [['sl-start', 'a'], ['sl-end', 'b']]) {
            const el = document.getElementById(id);
            if (!el) continue;
            const finishBoundary = e => {
                if (!activeHandleDrag || activeHandleDrag.kind !== 'boundary' || activeHandleDrag.key !== key ||
                    activeHandleDrag.pointerId !== e.pointerId) return;
                const d = activeHandleDrag;
                activeHandleDrag = null;
                const committed = e.type === 'pointerup' || e.type === 'lostpointercapture';
                if (committed && d.revision === gestureRevision && editable()) {
                    const changed = snapshotEditChanged(d.snapshot);
                    if (changed) {
                        invalidateSilence();
                        pushUndoSnapshot(d.snapshot);
                    } else if (d.initialUpdate) {
                        receive(d.initialUpdate);
                    }
                    render();
                    if (changed) scheduleAutoPreview('clip', key === 'a' ? 'start' : 'end', [state.a, state.b]);
                } else if (d.snapshot) {
                    restoreHandleSnapshot(d.snapshot, false);
                    if (d.initialUpdate) receive(d.initialUpdate);
                    render();
                }
            };
            el.addEventListener('pointerdown', e => {
                if (!editable() || pinchState || wasPinchedThisGesture || wrapPointers.size >= 2) return;
                e.stopPropagation();
                cancelAutoPreview();
                const snap = captureEditSnapshot();
                activeHandleDrag = {
                    kind: 'boundary',
                    key,
                    el,
                    pointerId: e.pointerId,
                    pointerType: e.pointerType || '',
                    snapshot: snap,
                    map: buildTimelineMap(),
                    revision: gestureRevision,
                    finish: finishBoundary,
                };
                if (typeof el.setPointerCapture === 'function') {
                    try { el.setPointerCapture(e.pointerId); } catch (_) {}
                }
            });
            el.addEventListener('pointermove', e => {
                if (!activeHandleDrag || activeHandleDrag.kind !== 'boundary' || activeHandleDrag.key !== key ||
                    activeHandleDrag.pointerId !== e.pointerId || activeHandleDrag.revision !== gestureRevision ||
                    !editable() || pinchState) return;
                const frame = pointerFrame(e, waveSvg);
                if (frame === null) return;
                moveBoundary(key, frame);
                render();
            });
            el.addEventListener('pointerup', finishBoundary);
            el.addEventListener('pointercancel', finishBoundary);
            el.addEventListener('lostpointercapture', finishBoundary);
            el.addEventListener('keydown', e => {
                if (!editable()) return;
                if (!['ArrowLeft', 'ArrowRight'].includes(e.key)) return;
                e.preventDefault();
                cancelAutoPreview();
                remember();
                const delta = (e.key === 'ArrowLeft' ? -0.1 : 0.1) * state.sampleRate;
                moveBoundary(key, state[key] + delta);
                render();
            });
        }

        // Cut / draft edge dragging
        const cutHandles = document.getElementById('sl-cut-handles');
        if (cutHandles) {
            const finishCutDrag = e => {
                if (!activeHandleDrag || activeHandleDrag.kind !== 'cutEdge' || activeHandleDrag.pointerId !== e.pointerId) return;
                const d = activeHandleDrag;
                activeHandleDrag = null;
                const committed = e.type === 'pointerup' || e.type === 'lostpointercapture';
                if (committed && d.revision === gestureRevision && editable() && state[d.target][d.index]) {
                    const anchor = intervalAnchor(state[d.target][d.index]);
                    const edgeName = d.edge === 0 ? 'start' : 'end';
                    if (d.target === 'suggestions') {
                        const prevDraft = d.snapshot && d.snapshot.suggestions[d.index];
                        const curDraft = state.suggestions[d.index];
                        const draftChanged = Boolean(prevDraft && curDraft &&
                            (Math.round(prevDraft[0]) !== Math.round(curDraft[0]) || Math.round(prevDraft[1]) !== Math.round(curDraft[1])));
                        state.suggestions = mergeSuggestionList(state.suggestions);
                        state.activeSuggestion = state.suggestions.findIndex(s => s[0] <= anchor && anchor <= s[1]);
                        if (state.activeSuggestion < 0 && state.suggestions.length) state.activeSuggestion = 0;
                        if (d.initialUpdate) receive(d.initialUpdate);
                        render();
                        if (draftChanged && state.activeSuggestion >= 0 && state.suggestions[state.activeSuggestion]) {
                            scheduleAutoPreview('suggestion', edgeName, state.suggestions[state.activeSuggestion]);
                        }
                    } else {
                        state.cuts = mergeAndNormalizeCuts(state.cuts);
                        state.activeCut = state.cuts.findIndex(c => c[0] <= anchor && anchor < c[1]);
                        const changed = snapshotEditChanged(d.snapshot);
                        if (changed) {
                            invalidateSilence();
                            pushUndoSnapshot(d.snapshot);
                        } else if (d.initialUpdate) {
                            receive(d.initialUpdate);
                        }
                        render();
                        if (changed && state.activeCut >= 0 && state.cuts[state.activeCut]) {
                            scheduleAutoPreview('cut', edgeName, state.cuts[state.activeCut]);
                        }
                    }
                } else if (d.snapshot) {
                    restoreHandleSnapshot(d.snapshot, true);
                    if (d.initialUpdate) receive(d.initialUpdate);
                    render();
                }
            };
            cutHandles.addEventListener('pointerdown', e => {
                if (!editable() || pinchState || wasPinchedThisGesture || wrapPointers.size >= 2) return;
                const edgeEl = e.target.closest('[data-cut-edge]');
                const hasSuggestion = state.suggestions.length > 0 && state.activeSuggestion >= 0 && state.suggestions[state.activeSuggestion];
                const targetKind = hasSuggestion ? 'suggestions' : 'cuts';
                const targetIndex = hasSuggestion ? state.activeSuggestion : state.activeCut;
                const list = hasSuggestion ? state.suggestions : state.cuts;
                if (!edgeEl || !list[targetIndex]) return;
                e.stopPropagation();
                cancelAutoPreview();
                const snap = captureEditSnapshot();
                activeHandleDrag = {
                    kind: 'cutEdge',
                    target: targetKind,
                    index: targetIndex,
                    edge: parseInt(edgeEl.dataset.cutEdge, 10),
                    el: edgeEl,
                    pointerId: e.pointerId,
                    pointerType: e.pointerType || '',
                    snapshot: snap,
                    map: buildTimelineMap(),
                    revision: gestureRevision,
                    finish: finishCutDrag,
                };
                if (typeof edgeEl.setPointerCapture === 'function') {
                    try { edgeEl.setPointerCapture(e.pointerId); } catch (_) {}
                }
            });
            cutHandles.addEventListener('pointermove', e => {
                if (!activeHandleDrag || activeHandleDrag.kind !== 'cutEdge' ||
                    activeHandleDrag.pointerId !== e.pointerId || activeHandleDrag.revision !== gestureRevision ||
                    !editable() || pinchState) return;
                const c = state[activeHandleDrag.target][activeHandleDrag.index];
                if (!c) return;
                if (activeHandleDrag.target === 'cuts' && (c[1] <= state.a || c[0] >= state.b)) return;
                const frame = pointerFrame(e, waveSvg);
                if (frame === null) return;
                const rounded = Math.round(frame);
                if (activeHandleDrag.edge === 0) {
                    c[0] = clamp(rounded, state.a, Math.min(c[1], state.b) - 1);
                } else {
                    c[1] = clamp(rounded, Math.max(c[0], state.a) + 1, state.b);
                }
                render();
            });
            cutHandles.addEventListener('pointerup', finishCutDrag);
            cutHandles.addEventListener('pointercancel', finishCutDrag);
            cutHandles.addEventListener('lostpointercapture', finishCutDrag);
        }

        // Zoomed waveform gestures: pan and tap across wave background and collapsed seams (2-finger pinch via waveWrap)
        if (waveWrap && waveSvg) {
            waveWrap.addEventListener('pointerdown', e => {
                if (e.target && e.target.closest && (e.target.closest('.sl-boundary') || e.target.closest('[data-cut-edge]') || e.target.closest('.sl-playhead'))) return;
                if (waveGesture && waveGesture.revision !== gestureRevision) { points.clear(); waveGesture = null; }
                const onSeam = Boolean(e.target && e.target.closest && e.target.closest('[data-edit-cut]'));
                if (!onSeam && typeof waveSvg.setPointerCapture === 'function' && e.target === waveSvg) {
                    try { waveSvg.setPointerCapture(e.pointerId); } catch (_) {}
                }
                points.set(e.pointerId, { x: e.clientX, y: e.clientY, pointerType: e.pointerType || '' });
                if (points.size === 1 && !pinchState && !wasPinchedThisGesture) {
                    suppressNextSeamClick = false;
                    clearSuppressClickTimer();
                    const map = buildTimelineMap();
                    waveGesture = {
                        x: e.clientX,
                        y: e.clientY,
                        axis: null,
                        viewWx: viewWorldX(map),
                        moved: false,
                        onSeam,
                        revision: gestureRevision,
                    };
                } else if (points.size >= 2) {
                    waveGesture = null;
                }
            });

            waveWrap.addEventListener('pointermove', e => {
                if (!points.has(e.pointerId) || !waveGesture || waveGesture.revision !== gestureRevision || !state.isOpen || pinchState || wasPinchedThisGesture) return;
                points.set(e.pointerId, { x: e.clientX, y: e.clientY, pointerType: e.pointerType || '' });
                if (points.size === 1) {
                    const dx = e.clientX - waveGesture.x;
                    const dy = e.clientY - waveGesture.y;
                    if (!waveGesture.axis && Math.max(Math.abs(dx), Math.abs(dy)) > 6) {
                        waveGesture.axis = Math.abs(dy) > Math.abs(dx) ? 'vertical' : 'horizontal';
                        waveGesture.moved = true;
                        if (waveGesture.onSeam) suppressNextSeamClick = true;
                    }
                    if (waveGesture.axis === 'horizontal') {
                        const map = buildTimelineMap();
                        const nextWx = clamp(waveGesture.viewWx - dx, 0, Math.max(0, map.worldTotal - map.w));
                        state.view = worldXToFrame(nextWx, map);
                        render();
                    }
                }
            });

            const finishWaveGesture = e => {
                if (!points.has(e.pointerId)) return;
                const g = waveGesture;
                points.delete(e.pointerId);
                if (!points.size) waveGesture = null;
                if (g && g.onSeam) {
                    if (revealAppendedTail) render();
                    return;
                }
                if (g && g.revision === gestureRevision && state.isOpen && !g.moved && !pinchState && !wasPinchedThisGesture) {
                    const frac = pointerFraction(e, waveSvg);
                    if (frac !== null) {
                        const map = buildTimelineMap();
                        const viewWx = viewWorldX(map);
                        const tapPx = frac * map.w;
                        const tapFrame = clamp(xToFrame(tapPx, map, viewWx), map.start, map.end);
                        if (state.suggestions.length > 0) {
                            const hitSug = state.suggestions.findIndex(s => {
                                const sl = frameToX(s[0], map, viewWx);
                                const sr = frameToX(s[1], map, viewWx);
                                return tapPx >= sl - 6 && tapPx <= sr + 6;
                            });
                            if (hitSug >= 0) {
                                cancelAutoPreview();
                                state.activeSuggestion = hitSug;
                                render();
                                return;
                            }
                        } else if (state.activeCut === -1 && state.mode !== 'original') {
                            const hitCut = state.cuts.findIndex(c => {
                                const cs = Math.max(state.a, c[0]);
                                const ce = Math.min(state.b, c[1]);
                                if (ce <= cs) return false;
                                const cl = frameToX(cs, map, viewWx);
                                const cr = frameToX(ce, map, viewWx);
                                return tapPx >= cl - 4 && tapPx <= cr + 4;
                            });
                            if (hitCut >= 0) {
                                cancelAutoPreview();
                                focusCut(hitCut);
                                render();
                                return;
                            }
                        }
                        cancelAutoPreview();
                        state.cursor = Math.round(tapFrame);
                        send('seek');
                    }
                }
                render();
            };
            window.addEventListener('pointerup', finishWaveGesture);
            window.addEventListener('pointercancel', e => {
                if (points.delete(e.pointerId) && !points.size) waveGesture = null;
            });
        }

        // Overview bar: continuous viewport drag without jump, tap to reposition
        const overviewSvg = document.getElementById('sl-overview');
        if (overviewSvg) {
            overviewSvg.addEventListener('pointerdown', e => {
                const r = overviewSvg.getBoundingClientRect();
                if (r.width <= 0) return;
                const x = e.clientX - r.left;
                const map = buildTimelineMap();
                const viewWx = viewWorldX(map);
                const visStart = state.view;
                const visEnd = xToFrame(map.w, map, viewWx);
                const span = map.span;
                const viewLeftPx = ((visStart - map.start) / span) * r.width;
                const viewRightPx = ((visEnd - map.start) / span) * r.width;
                if (typeof overviewSvg.setPointerCapture === 'function') {
                    try { overviewSvg.setPointerCapture(e.pointerId); } catch (_) {}
                }

                const anchor = x < viewLeftPx - 6 || x > viewRightPx + 6
                    ? viewForAnchorAt(map.start + (x / r.width) * span, map.w / 2, map)
                    : state.view;
                overviewDrag = { pointerId: e.pointerId, x: e.clientX, y: e.clientY, axis: null,
                    view: anchor, total: span, widthPx: r.width, revision: gestureRevision };
            });

            overviewSvg.addEventListener('pointermove', e => {
                if (!overviewDrag || overviewDrag.revision !== gestureRevision || !state.isOpen || e.pointerId !== overviewDrag.pointerId) return;
                const dx = e.clientX - overviewDrag.x;
                const dy = e.clientY - overviewDrag.y;
                if (!overviewDrag.axis && Math.max(Math.abs(dx), Math.abs(dy)) > 6) {
                    overviewDrag.axis = Math.abs(dy) > Math.abs(dx) ? 'vertical' : 'horizontal';
                }
                if (overviewDrag.axis !== 'horizontal') return;
                state.view = boundedView(overviewDrag.view + (dx / overviewDrag.widthPx) * overviewDrag.total);
                render();
            });

            const finishOverviewDrag = e => {
                if (!overviewDrag || (e.type !== 'blur' && overviewDrag.pointerId !== e.pointerId)) return;
                overviewDrag = null;
                if (state.isOpen && !state.collapsed) reportPreferredSize();
            };
            overviewSvg.addEventListener('pointerup', e => {
                if (overviewDrag && overviewDrag.revision === gestureRevision && state.isOpen &&
                    overviewDrag.pointerId === e.pointerId && !overviewDrag.axis) {
                    state.view = overviewDrag.view;
                    render();
                }
                finishOverviewDrag(e);
            });
            overviewSvg.addEventListener('lostpointercapture', finishOverviewDrag);
            window.addEventListener('pointerup', finishOverviewDrag);
            window.addEventListener('pointercancel', finishOverviewDrag);
            window.addEventListener('blur', finishOverviewDrag);
        }

        // Playhead range input: seeks playhead without panning
        const playhead = document.getElementById('sl-playhead');
        if (playhead) {
            const endPlayhead = e => {
                if (activeHandleDrag && activeHandleDrag.kind === 'playhead' && activeHandleDrag.pointerId === e.pointerId) {
                    activeHandleDrag = null;
                    if (state.isOpen && !state.collapsed) reportPreferredSize();
                }
            };
            playhead.addEventListener('pointerdown', e => {
                if (!state.isOpen || pinchState || wasPinchedThisGesture || wrapPointers.size >= 2) return;
                activeHandleDrag = {
                    kind: 'playhead',
                    el: playhead,
                    pointerId: e.pointerId,
                    pointerType: e.pointerType || '',
                    cursorBefore: state.cursor,
                    revision: gestureRevision,
                    finish: endPlayhead,
                };
            });
            playhead.addEventListener('input', e => {
                if (pinchState || wasPinchedThisGesture || (activeHandleDrag && activeHandleDrag.kind !== 'playhead')) {
                    render();
                    return;
                }
                const px = parseFloat(e.target.value);
                const map = buildTimelineMap();
                cancelAutoPreview();
                state.cursor = Math.round(clamp(xToFrame(px, map, viewWorldX(map)), map.start, map.end));
                send('seek');
                render();
            });
            playhead.addEventListener('pointerup', endPlayhead);
            playhead.addEventListener('pointercancel', endPlayhead);
            playhead.addEventListener('lostpointercapture', endPlayhead);
        }

        function bind(id, event, handler) {
            const el = typeof id === 'string' ? document.getElementById(id) : id;
            const edits = ['sl-action-cut', 'sl-cuts', 'sl-cut-seams', 'sl-action-undo', 'sl-action-accept-silence'];
            if (el) el.addEventListener(event, e => {
                if (!editable() && edits.includes(id)) return;
                handler(e);
            });
        }

        function switchMode(nextMode) {
            cancelAutoPreview();
            if (state.mode === nextMode) {
                render();
                return;
            }
            const oldMap = buildTimelineMap();
            const oldWx = viewWorldX(oldMap);
            const curPx = frameToX(state.cursor, oldMap, oldWx);
            const curInView = curPx >= 0 && curPx <= oldMap.w;
            const anchorFrame = curInView ? state.cursor : xToFrame(oldMap.w / 2, oldMap, oldWx);
            const pivotPx = curInView ? curPx : oldMap.w / 2;

            state.mode = nextMode;
            if (nextMode === 'original') state.activeCut = -1;
            const baseNewMap = buildTimelineMap();
            state.width = boundedLinearWidth(state.width || baseNewMap.span, baseNewMap);
            const newMap = buildTimelineMap(baseNewMap.w);
            state.view = viewForAnchorAt(anchorFrame, pivotPx, newMap);
            if (state.playing) send('seek');
            render();
        }

        function zoomBy(factor) {
            const map = buildTimelineMap();
            const viewWx = viewWorldX(map);
            const curPx = frameToX(state.cursor, map, viewWx);
            const cursorInView = curPx >= 0 && curPx <= map.w;
            const anchorFrame = cursorInView ? state.cursor : xToFrame(map.w / 2, map, viewWx);
            const pivotPx = cursorInView ? curPx : map.w / 2;
            const nextEff = boundedWidth(map.effWidth * factor, map);
            state.width = nextEff >= map.maxWidth - 0.5
                ? map.span
                : clamp(nextEff, map.minLinearWidth, map.span);
            const newMap = buildTimelineMap(map.w, nextEff);
            state.view = viewForAnchorAt(anchorFrame, pivotPx, newMap);
            render();
        }

        // Buttons & controls
        bind('sl-action-play', 'click', () => {
            cancelAutoPreview();
            if (activeHold) finishActiveHold({ commit: true, schedulePreview: false });
            const nextPlaying = !state.playing;
            if (nextPlaying) {
                const a = Math.round(state.a);
                const b = Math.round(state.b);
                let cur = Math.round(state.cursor);
                if (cur < a || cur >= b) {
                    cur = a;
                } else if (state.mode === 'result') {
                    const cuts = normalizedCuts(a, b, state.cuts).map(c => c.map(Math.round));
                    const kept = keptIntervals(a, b, cuts);
                    if (kept.length > 0 && !kept.some(seg => seg[1] > cur)) cur = a;
                }
                state.cursor = cur;
                if (!send('play')) return;
                state.playing = true;
            } else {
                if (!send('pause')) return;
                state.playing = false;
            }
            render();
        });

        bind('sl-mode-result', 'click', () => switchMode('result'));

        bind('sl-mode-original', 'click', () => switchMode('original'));

        bind('sl-action-fit-selection', 'click', () => {
            if (!editable()) return;
            fitActiveTargetToView();
        });

        bind('sl-action-zoom-in', 'click', () => zoomBy(1 / 1.6));

        bind('sl-action-zoom-out', 'click', () => zoomBy(1.6));

        bind('sl-action-fine-tune', 'click', () => {
            if (!editable()) return;
            closeSpeedMenu(false);
            if (state.fineControlsOpen) finishActiveHold({ commit: true, schedulePreview: false });
            state.fineControlsOpen = !state.fineControlsOpen;
            if (!state.fineControlsOpen) closeTargetMenu(false);
            send('nudgeSettings', { fineControlsOpen: state.fineControlsOpen });
            render();
            if (state.fineControlsOpen) {
                const panel = document.getElementById('sl-nudge-panel');
                if (panel && typeof panel.scrollIntoView === 'function') {
                    panel.scrollIntoView({ block: 'nearest' });
                }
            }
        });

        bind('sl-action-auto-preview', 'click', () => {
            if (!editable()) return;
            state.autoPreview = !state.autoPreview;
            if (!state.autoPreview) cancelAutoPreview();
            render();
        });

        bind('sl-nudge-target', 'click', () => {
            const menu = document.getElementById('sl-target-menu');
            if (menu && !menu.hidden) closeTargetMenu(false);
            else openTargetMenu();
        });

        const targetBackdrop = document.getElementById('sl-target-backdrop');
        if (targetBackdrop) {
            const absorbTargetPointer = e => {
                e.stopPropagation();
            };
            targetBackdrop.addEventListener('pointerdown', absorbTargetPointer);
            targetBackdrop.addEventListener('pointerup', absorbTargetPointer);
            targetBackdrop.addEventListener('click', e => {
                e.stopPropagation();
                e.preventDefault();
                closeTargetMenu(true);
            });
        }

        const targetMenuEl = document.getElementById('sl-target-menu');
        if (targetMenuEl) {
            targetMenuEl.addEventListener('click', e => {
                const option = e.target.closest('[data-target-kind]');
                if (!option) return;
                e.stopPropagation();
                selectNudgeTarget(option.dataset.targetKind, parseInt(option.dataset.targetIndex, 10));
            });
            targetMenuEl.addEventListener('keydown', e => {
                if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                    e.preventDefault();
                    const options = [...targetMenuEl.querySelectorAll('[data-target-kind]')];
                    if (!options.length) return;
                    const idx = options.indexOf(document.activeElement);
                    const nextIdx = e.key === 'ArrowDown'
                        ? (idx + 1) % options.length
                        : (idx - 1 + options.length) % options.length;
                    options[nextIdx].focus();
                }
            });
        }

        function attachStepHold(id, delta) {
            const btn = document.getElementById(id);
            if (!btn) return;
            const persistStep = () => {
                send('nudgeSettings', { nudgeStepMillis: state.nudgeStepMillis });
            };
            btn.addEventListener('pointerdown', e => {
                if ((e.button !== undefined && e.button !== 0) || btn.disabled || !editable()) return;
                e.preventDefault();
                finishActiveHold({ commit: true, schedulePreview: false });
                clearHandledHoldClick();
                handledHoldClickBtn = btn;
                let changed = applyStepDelta(delta);
                if (changed && btn.disabled) {
                    persistStep();
                    scheduleClearHandledHoldClick(btn);
                    return;
                }
                const hold = {
                    kind: 'step',
                    el: btn,
                    pointerId: e.pointerId,
                    changed,
                    delayTimer: null,
                    repeatTimer: null,
                    commit: () => { if (hold.changed) persistStep(); },
                };
                activeHold = hold;
                if (typeof btn.setPointerCapture === 'function') {
                    try { btn.setPointerCapture(e.pointerId); } catch (_) {}
                }
                hold.delayTimer = setTimeout(() => {
                    if (activeHold !== hold) return;
                    hold.delayTimer = null;
                    hold.repeatTimer = setInterval(() => {
                        if (activeHold !== hold || !editable()) {
                            finishActiveHold({ commit: true, schedulePreview: false });
                            return;
                        }
                        if (applyStepDelta(delta)) {
                            hold.changed = true;
                            if (btn.disabled) {
                                finishActiveHold({ commit: true, schedulePreview: false });
                            }
                        } else {
                            finishActiveHold({ commit: true, schedulePreview: false });
                        }
                    }, HOLD_REPEAT_MS);
                }, HOLD_DELAY_MS);
            });
            const finishStep = e => {
                if (!activeHold || activeHold.kind !== 'step' || activeHold.el !== btn || activeHold.pointerId !== e.pointerId) return;
                finishActiveHold({ commit: true, schedulePreview: false });
                if (e.type === 'pointercancel') {
                    if (handledHoldClickBtn === btn) clearHandledHoldClick();
                } else {
                    scheduleClearHandledHoldClick(btn);
                }
            };
            btn.addEventListener('pointerup', finishStep);
            btn.addEventListener('pointercancel', finishStep);
            btn.addEventListener('lostpointercapture', finishStep);
            btn.addEventListener('click', () => {
                if (handledHoldClickBtn === btn) {
                    clearHandledHoldClick();
                    return;
                }
                if (btn.disabled || !editable()) return;
                if (applyStepDelta(delta)) persistStep();
            });
        }

        attachStepHold('sl-step-dec', -1);
        attachStepHold('sl-step-inc', 1);

        function commitNudgeGesture(beforeSnapshot, targetKind, edge, moved, allowAutoPreview = true) {
            if (!moved) {
                render();
                return;
            }
            if (targetKind === 'clip') {
                const changed = snapshotEditChanged(beforeSnapshot);
                if (changed) {
                    state.initialSequence = -1;
                    invalidateSilence();
                    pushUndoSnapshot(beforeSnapshot);
                }
                render();
                if (changed && allowAutoPreview) scheduleAutoPreview('clip', edge, [state.a, state.b]);
                return;
            }
            if (targetKind === 'cut') {
                const cur = state.cuts[state.activeCut];
                const anchor = cur ? intervalAnchor(cur) : state.a;
                state.cuts = mergeAndNormalizeCuts(state.cuts);
                state.activeCut = state.cuts.findIndex(c => c[0] <= anchor && anchor < c[1]);
                const changed = snapshotEditChanged(beforeSnapshot);
                if (changed) {
                    state.initialSequence = -1;
                    invalidateSilence();
                    pushUndoSnapshot(beforeSnapshot);
                }
                render();
                if (changed && allowAutoPreview && state.activeCut >= 0 && state.cuts[state.activeCut]) {
                    scheduleAutoPreview('cut', edge, state.cuts[state.activeCut]);
                }
                return;
            }
            const curDraft = state.suggestions[state.activeSuggestion];
            const anchor = curDraft ? intervalAnchor(curDraft) : state.a;
            state.suggestions = mergeSuggestionList(state.suggestions);
            state.activeSuggestion = state.suggestions.findIndex(s => s[0] <= anchor && anchor <= s[1]);
            if (state.activeSuggestion < 0 && state.suggestions.length) state.activeSuggestion = 0;
            render();
            if (allowAutoPreview && state.activeSuggestion >= 0 && state.suggestions[state.activeSuggestion]) {
                scheduleAutoPreview('suggestion', edge, state.suggestions[state.activeSuggestion]);
            }
        }

        for (const btn of document.querySelectorAll('.sl-nudge-btn')) {
            const edge = btn.dataset.nudgeEdge;
            const dir = parseInt(btn.dataset.nudgeDir, 10);
            btn.addEventListener('pointerdown', e => {
                if ((e.button !== undefined && e.button !== 0) || btn.disabled || !editable()) return;
                e.preventDefault();
                finishActiveHold({ commit: true, schedulePreview: false });
                cancelAutoPreview();
                closeTargetMenu(false);
                closeSpeedMenu(false);
                clearHandledHoldClick();
                handledHoldClickBtn = btn;
                const beforeSnapshot = captureEditSnapshot();
                const target = activeNudgeTarget();
                const hold = {
                    kind: 'nudge',
                    el: btn,
                    pointerId: e.pointerId,
                    beforeSnapshot,
                    targetKind: target.kind,
                    targetIndex: target.index,
                    edge,
                    moved: false,
                    delayTimer: null,
                    repeatTimer: null,
                    commit: schedulePreview => commitNudgeGesture(hold.beforeSnapshot, hold.targetKind, hold.edge, hold.moved, schedulePreview),
                };
                activeHold = hold;
                if (typeof btn.setPointerCapture === 'function') {
                    try { btn.setPointerCapture(e.pointerId); } catch (_) {}
                }
                const runStep = () => {
                    const res = applyNudgeStep(edge, dir, { kind: hold.targetKind, index: hold.targetIndex });
                    if (res) {
                        if (!hold.moved && state.playing) {
                            state.playing = false;
                            send('pause');
                        }
                        hold.moved = true;
                        render();
                        return true;
                    }
                    return false;
                };
                runStep();
                hold.delayTimer = setTimeout(() => {
                    if (activeHold !== hold) return;
                    hold.delayTimer = null;
                    hold.repeatTimer = setInterval(() => {
                        if (activeHold !== hold || !editable()) {
                            finishActiveHold({ commit: true, schedulePreview: false });
                            return;
                        }
                        runStep();
                    }, HOLD_REPEAT_MS);
                }, HOLD_DELAY_MS);
            });
            const finishNudge = e => {
                if (!activeHold || activeHold.kind !== 'nudge' || activeHold.el !== btn || activeHold.pointerId !== e.pointerId) return;
                finishActiveHold({ commit: true, schedulePreview: e.type !== 'pointercancel' });
                if (e.type === 'pointercancel') {
                    if (handledHoldClickBtn === btn) clearHandledHoldClick();
                } else {
                    scheduleClearHandledHoldClick(btn);
                }
            };
            btn.addEventListener('pointerup', finishNudge);
            btn.addEventListener('pointercancel', finishNudge);
            btn.addEventListener('lostpointercapture', finishNudge);
            btn.addEventListener('click', () => {
                if (handledHoldClickBtn === btn) {
                    clearHandledHoldClick();
                    return;
                }
                if (btn.disabled || !editable()) return;
                cancelAutoPreview();
                closeTargetMenu(false);
                closeSpeedMenu(false);
                const beforeSnapshot = captureEditSnapshot();
                const target = activeNudgeTarget();
                const res = applyNudgeStep(edge, dir);
                if (res && state.playing) {
                    state.playing = false;
                    send('pause');
                }
                commitNudgeGesture(beforeSnapshot, target.kind, edge, Boolean(res), true);
            });
        }

        const finishStaleInteraction = e => {
            if (activeHandleDrag && activeHandleDrag.pointerId === e.pointerId && typeof activeHandleDrag.finish === 'function') {
                activeHandleDrag.finish(e);
            }
            if (activeHold && activeHold.pointerId === e.pointerId) {
                const btn = activeHold.el;
                finishActiveHold({ commit: true, schedulePreview: e.type === 'pointerup' });
                if (e.type === 'pointercancel') {
                    if (handledHoldClickBtn === btn) clearHandledHoldClick();
                } else {
                    scheduleClearHandledHoldClick(btn);
                }
            }
        };
        window.addEventListener('pointerup', finishStaleInteraction);
        window.addEventListener('pointercancel', finishStaleInteraction);
        window.addEventListener('blur', () => {
            finishActiveHold({ commit: true, schedulePreview: false });
            if (activeHandleDrag && typeof activeHandleDrag.finish === 'function') {
                activeHandleDrag.finish({ type: 'pointercancel', pointerId: activeHandleDrag.pointerId });
            }
        });

        bind('sl-action-cut', 'click', event => {
            closeSpeedMenu(false);
            closeTargetMenu(false);
            cancelAutoPreview();
            silenceRequestCount++;
            const map0 = buildTimelineMap();
            const viewWx0 = viewWorldX(map0);
            let visStart = state.view;
            let visEnd = xToFrame(map0.w, map0, viewWx0);
            let availStart = Math.max(state.a, visStart);
            let availEnd = Math.min(state.b, visEnd);
            if (availEnd <= availStart) {
                focusIntervalPreservingZoom(state.a, state.b);
                const map1 = buildTimelineMap();
                const viewWx1 = viewWorldX(map1);
                visStart = state.view;
                visEnd = xToFrame(map1.w, map1, viewWx1);
                availStart = Math.max(state.a, visStart);
                availEnd = Math.min(state.b, visEnd);
            }
            const intA = Math.round(state.a);
            const intB = Math.round(state.b);
            let s0 = Math.max(intA, Math.floor(availStart));
            let s1 = Math.min(intB, Math.ceil(availEnd));
            if (s1 <= s0) { s0 = intA; s1 = intB; }
            if (s1 <= s0) return;
            const anchor = (state.cursor >= s0 && state.cursor <= s1) ? state.cursor : (s0 + s1) / 2;
            // Start the draft on visible kept audio so its handles are usable beside a collapsed seam.
            const kept = [];
            let start = s0;
            for (const [cutStart, cutEnd] of normalizedCuts(s0, s1)) {
                if (cutStart > start) kept.push([start, cutStart]);
                start = cutEnd;
            }
            if (start < s1) kept.push([start, s1]);
            if (kept.length) {
                const distance = ([a, b]) => Math.abs(clamp(anchor, a, b) - anchor);
                [s0, s1] = kept.reduce((nearest, range) => distance(range) < distance(nearest) ? range : nearest);
            }
            const spanAvail = s1 - s0;
            const minDraft = Math.min(spanAvail, Math.max(1, Math.round(0.2 * state.sampleRate)));
            const draftFrames = clamp(Math.round(0.2 * Math.min(state.width, spanAvail)), minDraft, spanAvail);
            const cutStart = clamp(Math.round(anchor - draftFrames * 0.25), s0, s1 - draftFrames);
            const cutEnd = Math.min(s1, cutStart + draftFrames);
            if (cutEnd <= cutStart) return;
            if (state.suggestions.length === 0) {
                suggestionOrigin = 'cut';
            } else if (suggestionOrigin === 'silence') {
                suggestionOrigin = 'mixed';
            }
            state.suggestions.push([cutStart, cutEnd]);
            state.activeSuggestion = state.suggestions.length - 1;
            render();
            presentCutActions(event.detail === 0 ? event.currentTarget : null);
        });

        bind('sl-cut-seams', 'click', e => {
            if (suppressNextSeamClick || wasPinchedThisGesture) {
                suppressNextSeamClick = false;
                clearSuppressClickTimer();
                return;
            }
            const seamBtn = e.target.closest('[data-edit-cut]');
            if (!seamBtn) return;
            e.stopPropagation();
            const idx = parseInt(seamBtn.dataset.editCut, 10);
            if (!Number.isFinite(idx) || !state.cuts[idx]) return;
            cancelAutoPreview();
            focusCut(idx);
            render();
        });

        bind('sl-action-silence', 'click', event => {
            cancelAutoPreview();
            invalidateSilence();
            silenceFromKeyboard = event.detail === 0;
            render();
            send('silence', { request: silenceRequestCount });
        });

        bind('sl-action-silence-settings', 'click', showSilenceSettings);

        bind('sl-action-speed', 'click', () => {
            const menu = document.getElementById('sl-speed-menu');
            if (menu && !menu.hidden) closeSpeedMenu(false);
            else openSpeedMenu();
        });

        const speedBackdrop = document.getElementById('sl-speed-backdrop');
        if (speedBackdrop) {
            const absorbPointer = e => {
                e.stopPropagation();
            };
            speedBackdrop.addEventListener('pointerdown', absorbPointer);
            speedBackdrop.addEventListener('pointerup', absorbPointer);
            speedBackdrop.addEventListener('click', e => {
                e.stopPropagation();
                e.preventDefault();
                closeSpeedMenu(true);
            });
        }

        const speedMenuEl = document.getElementById('sl-speed-menu');
        if (speedMenuEl) {
            speedMenuEl.addEventListener('click', e => {
                const option = e.target.closest('[data-speed]');
                if (!option) return;
                e.stopPropagation();
                selectSpeed(parseFloat(option.dataset.speed));
            });
            speedMenuEl.addEventListener('keydown', e => {
                if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                    e.preventDefault();
                    const options = [...speedMenuEl.querySelectorAll('[data-speed]')];
                    if (!options.length) return;
                    const idx = options.indexOf(document.activeElement);
                    const nextIdx = e.key === 'ArrowDown'
                        ? (idx + 1) % options.length
                        : (idx - 1 + options.length) % options.length;
                    options[nextIdx].focus();
                }
            });
        }

        if (editor) {
            editor.addEventListener('keydown', e => {
                if (e.key !== 'Escape') return;
                const targetMenu = document.getElementById('sl-target-menu');
                if (targetMenu && !targetMenu.hidden) {
                    e.preventDefault();
                    e.stopPropagation();
                    closeTargetMenu(true);
                    return;
                }
                const menu = document.getElementById('sl-speed-menu');
                if (menu && !menu.hidden) {
                    e.preventDefault();
                    e.stopPropagation();
                    closeSpeedMenu(true);
                }
            });
        }

        bind('sl-action-undo', 'click', () => {
            if (!editable() || undo.length === 0 || ['exporting', 'opening'].includes(state.phase)) return;
            cancelAutoPreview();
            const old = undo.pop();
            if (old) {
                invalidateSilence();
                state.a = old.a;
                state.b = old.b;
                state.cuts = old.cuts;
                state.activeCut = -1;
                checkDirty();
                render();
            }
        });

        bind('sl-action-accept-silence', 'click', () => {
            cancelAutoPreview();
            if (state.suggestions.length) {
                const before = captureEditSnapshot();
                state.cuts = mergeAndNormalizeCuts([...state.cuts, ...state.suggestions]);
                invalidateSilence();
                if (snapshotEditChanged(before)) {
                    state.initialSequence = -1;
                    state.activeCut = -1;
                    pushUndoSnapshot(before);
                }
                render();
            } else if (state.activeCut >= 0) {
                state.activeCut = -1;
                render();
            }
        });

        bind('sl-action-reject-silence', 'click', () => {
            cancelAutoPreview();
            invalidateSilence();
            render();
        });

        bind('sl-action-refresh', 'click', () => {
            cancelAutoPreview();
            send('refresh');
        });

        bind('sl-action-expand', 'click', () => {
            closeSpeedMenu(false);
            closeTargetMenu(false);
            state.expanded = !state.expanded;
            state.collapsed = false;
            applyHostBoundsClasses();
            beginHostResizeWait();
            send('expand', { expanded: state.expanded });
            render();
        });

        bind('sl-action-collapse', 'click', () => {
            closeSpeedMenu(false);
            closeTargetMenu(false);
            finishActiveHold({ commit: true, schedulePreview: false });
            cancelAutoPreview();
            state.collapsed = true;
            send('collapse', { collapsed: true });
            render();
        });

        bind('sl-editor-pill', 'click', () => {
            if (suppressPillClick) {
                suppressPillClick = false;
                if (suppressPillClickTimer !== null) {
                    clearTimeout(suppressPillClickTimer);
                    suppressPillClickTimer = null;
                }
                return;
            }
            state.collapsed = false;
            beginHostResizeWait();
            send('collapse', { collapsed: false });
            render();
        });

        bind('sl-action-info', 'click', showInfoDialog);

        bind('sl-action-cancel', 'click', () => {
            requestCancel(state.operation);
        });

        bind('sl-action-without', 'click', () => {
            finishActiveHold({ commit: true, schedulePreview: false });
            cancelAutoPreview();
            send('without');
        });

        bind('sl-action-add', 'click', () => {
            if (['exporting', 'opening'].includes(state.phase)) return;
            finishActiveHold({ commit: true, schedulePreview: false });
            cancelAutoPreview();
            if (roundedOutputFrames() <= 0) {
                showMessage(labelOf('audio_editor_empty_output', 'Selected range is empty. Adjust selection or cuts.'), true);
                return;
            }
            if (send('save')) {
                hideMessage();
                state.phase = 'exporting';
                updateBusy();
            }
        });

        if (dialogLayer) {
            dialogLayer.addEventListener('keydown', e => {
                if (e.key === 'Escape' && state.isOpen && !dialogLayer.hidden) {
                    e.preventDefault();
                    requestCancel(state.operation);
                }
            });
        }

        const toastEl = document.querySelector('.sl-toast');
        if (toastEl) toastEl.addEventListener('click', hideMessage);

        // Draggable custom scrollbar for .sl-editor-content
        const editorContent = document.getElementById('sl-editor-content');
        const scrollbar = document.getElementById('sl-scrollbar');
        const scrollThumb = document.getElementById('sl-scrollbar-thumb');
        if (editorContent) {
            editorContent.addEventListener('scroll', () => {
                hideTooltip();
                closeSpeedMenu(false);
                closeTargetMenu(false);
                updateScrollbar();
            });
            if (typeof ResizeObserver === 'function') {
                new ResizeObserver(updateScrollbar).observe(editorContent);
            }
        }
        if (editorContent && scrollbar && scrollThumb) {
            let dragState = null;
            scrollbar.addEventListener('pointerdown', e => {
                const maxScroll = editorContent.scrollHeight - editorContent.clientHeight;
                if (maxScroll <= 2) return;
                e.stopPropagation();
                e.preventDefault();
                if (typeof scrollbar.setPointerCapture === 'function') {
                    try { scrollbar.setPointerCapture(e.pointerId); } catch (_) {}
                }
                const trackRect = scrollbar.getBoundingClientRect();
                const thumbRect = scrollThumb.getBoundingClientRect();
                const trackHeight = Math.max(1, trackRect.height);
                const thumbHeight = Math.max(24, thumbRect.height || 24);
                const maxThumbTop = Math.max(1, trackHeight - thumbHeight);
                if (e.target !== scrollThumb) {
                    const targetTop = clamp(e.clientY - trackRect.top - thumbHeight / 2, 0, maxThumbTop);
                    editorContent.scrollTop = (targetTop / maxThumbTop) * maxScroll;
                    updateScrollbar();
                }
                dragState = {
                    pointerId: e.pointerId,
                    startY: e.clientY,
                    startScrollTop: editorContent.scrollTop,
                    maxThumbTop,
                    maxScroll,
                    revision: gestureRevision,
                };
                scrollbar.classList.add('sl-dragging');
            });
            scrollbar.addEventListener('pointermove', e => {
                if (!dragState || dragState.pointerId !== e.pointerId || dragState.revision !== gestureRevision) return;
                const dy = e.clientY - dragState.startY;
                editorContent.scrollTop = clamp(dragState.startScrollTop + (dy / dragState.maxThumbTop) * dragState.maxScroll, 0, dragState.maxScroll);
                updateScrollbar();
            });
            const endScrollDrag = e => {
                if (!dragState || dragState.pointerId !== e.pointerId) return;
                dragState = null;
                scrollbar.classList.remove('sl-dragging');
            };
            scrollbar.addEventListener('pointerup', endScrollDrag);
            scrollbar.addEventListener('pointercancel', endScrollDrag);
            scrollbar.addEventListener('lostpointercapture', endScrollDrag);
        }

        // Long-press tooltips on icon-only buttons (Android TooltipCompat behavior)
        if (editor) {
            let holdTimer = null;
            let holdBtn = null;
            let holdPointer = null;
            let holdX = 0;
            let holdY = 0;

            const cancelHold = () => {
                if (holdTimer !== null) clearTimeout(holdTimer);
                holdTimer = null;
                holdBtn = null;
                holdPointer = null;
            };

            editor.addEventListener('pointerdown', e => {
                const btn = e.target && e.target.closest ? e.target.closest('.sl-icon, [data-tooltip]') : null;
                hideTooltip();
                suppressClickButton = null;
                cancelHold();
                if (!btn || !btn.getAttribute('aria-label')) return;
                if (btn.classList.contains('sl-nudge-btn') || btn.classList.contains('sl-step-btn')) return;
                holdBtn = btn;
                holdPointer = e.pointerId;
                holdX = e.clientX || 0;
                holdY = e.clientY || 0;
                const holdRevision = gestureRevision;
                holdTimer = setTimeout(() => {
                    holdTimer = null;
                    if (state.isOpen && !state.collapsed && holdRevision === gestureRevision && holdBtn && holdBtn.isConnected) {
                        suppressClickButton = holdBtn;
                        showTooltip(holdBtn);
                    }
                    holdBtn = null;
                    holdPointer = null;
                }, 450);
            });

            editor.addEventListener('pointermove', e => {
                if (!holdBtn || e.pointerId !== holdPointer) return;
                const dx = (e.clientX || 0) - holdX;
                const dy = (e.clientY || 0) - holdY;
                if (Math.hypot(dx, dy) > 8) cancelHold();
            });

            editor.addEventListener('pointerup', e => {
                if (e.pointerId === holdPointer) cancelHold();
            });
            editor.addEventListener('pointercancel', e => {
                if (e.pointerId === holdPointer) {
                    cancelHold();
                    suppressClickButton = null;
                }
            });
            editor.addEventListener('click', e => {
                const btn = e.target && e.target.closest ? e.target.closest('.sl-icon, [data-tooltip]') : null;
                if (suppressClickButton && btn === suppressClickButton) {
                    suppressClickButton = null;
                    e.preventDefault();
                    e.stopImmediatePropagation();
                }
            }, true);
            editor.addEventListener('contextmenu', e => {
                if (e.target && e.target.closest && e.target.closest('.sl-icon, [data-tooltip]')) e.preventDefault();
            });
        }

        // Delegate cut chip selection and removal
        bind('sl-cuts', 'click', e => {
            const selectBtn = e.target.closest('[data-select-cut]');
            if (selectBtn) {
                cancelAutoPreview();
                focusCut(parseInt(selectBtn.dataset.selectCut, 10));
                render();
                return;
            }
            const removeBtn = e.target.closest('[data-remove-cut]');
            if (removeBtn) {
                cancelAutoPreview();
                remember();
                const idx = parseInt(removeBtn.dataset.removeCut, 10);
                state.cuts.splice(idx, 1);
                if (state.activeCut === idx) state.activeCut = -1;
                else if (state.activeCut > idx) state.activeCut--;
                render();
            }
        });
    }

    initListeners();
    window.addEventListener('resize', () => {
        finishActiveHold({ commit: true, schedulePreview: false });
        closeSpeedMenu(false);
        closeTargetMenu(false);
        gestureRevision++;
        if (resetWaveWrapTracking) resetWaveWrapTracking();
        if (awaitingHostResize) {
            const matchesHost = !hasHostBounds ||
                ((hostTargetWidth <= 0 || Math.abs(window.innerWidth - hostTargetWidth) <= 6) &&
                 (hostTargetHeight <= 0 || Math.abs(window.innerHeight - hostTargetHeight) <= 6));
            if (matchesHost) {
                awaitingHostResize = false;
                if (resizeSettleTimeout !== null) clearTimeout(resizeSettleTimeout);
                resizeSettleTimeout = null;
            }
        }
        if (state.isOpen) {
            lastStatusWrapKey = '';
            render();
        }
    });

    return {
        open,
        setHostBounds,
        receive,
        updateTimeline,
        updateCursor,
        setPlaying,
        setSilenceProposals,
        close,
        confirmDiscard,
        requestCancel,
        state,
    };
})();

if (typeof window !== 'undefined') {
    window.AudioEditor = AudioEditor;
}
