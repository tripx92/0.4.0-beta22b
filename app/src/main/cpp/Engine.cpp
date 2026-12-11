// Engine.cpp - команды, транспорт, запуск клипов (квантование, legato, ALT, gate, toggle, repeat, Next/Follow Actions).
#include "Engine.h"
#include "Slicer.h"
#include <chrono>
#include <thread>

namespace mdaw {

static const int Q_UNITS[9] = {0, 1, 2, 4, 8, 16, 32, 64, 128};  // в 1/16 долях (4 = 1 доля)

Engine::Engine() {
    for (int i = 0; i < MAX_SCENES; i++) sceneBpm[i] = 0.f;
    for (int t = 0; t < MAX_TRACKS; t++) { mtr[t][0] = 0.f; mtr[t][1] = 0.f; resetTrackRT(t); }
    mtrM[0] = mtrM[1] = 0.f; for (int i = 0; i < 4; i++) mtrR[i] = 0.f;
    rng.seed(2024); warp::initTables();
}

Engine::~Engine() {
    for (int t = 0; t < MAX_TRACKS; t++) for (int s = 0; s < WT_SLOTS; s++) { wtRelease(uiTab[t][s]); uiTab[t][s] = nullptr; }
    for (int t = 0; t < MAX_TRACKS; t++) {
        for (int s = 0; s < MAX_SCENES; s++) { sampleRelease(clips[t][s].sample); delete clips[t][s].notes; }
        delete trk[t].inst; for (auto* f : trk[t].fx) delete f; sampleRelease(trk[t].recBuf);
    }
    delete arr; delete sec;
    drainRetired();
}

void Engine::resetTrackRT(int t) {
    TrackRT& R = rt[t]; R = TrackRT();
    for (int i = 0; i < 128; i++) { R.noteHeld[i] = false; R.noteOff[i] = 0.f; R.recIdx[i] = -1; }
}

void Engine::retire(int kind, void* p) { if (p) { Retired r{kind, p}; retired.push(r); } }

void Engine::drainRetired() {
    Retired r;
    while (retired.pop(r)) {
        switch (r.kind) {
            case 1: sampleRelease((SampleData*)r.p); break;
            case 2: delete (NoteList*)r.p; break;
            case 3: delete (Instrument*)r.p; break;
            case 4: delete (Effect*)r.p; break;
            case 5: delete (ClipCfg*)r.p; break;
            case 6: delete (Arr*)r.p; break;
            case 7: delete (SliceSet*)r.p; break;
            case 8: delete (SecTree*)r.p; break;
            case 9: delete (TrSet*)r.p; break;
            case 10: wtRelease((WTable*)r.p); break;
        }
    }
}

void Engine::cmd(int op, int a, int b, int c, float f1, float f2, void* ptr) {
    std::lock_guard<std::mutex> g(pushMx);
    Cmd cm{op, a, b, c, f1, f2, ptr};
    for (int i = 0; i < 2000 && !cmds.push(cm); i++) std::this_thread::sleep_for(std::chrono::milliseconds(1));
}

// ------------------------------------------------------------------ команды
void Engine::applyCmd(const Cmd& c) {
    auto okT = [&](int t) { return t >= 0 && t < MAX_TRACKS && trk[t].exists; };
    switch (c.op) {
        case OP_PLAY: playing = true; lastQ = -1; lastBi = -1; break;
        case OP_STOP:
            playing = false; secPrev = -1.0; secOv = secOvQueued = secPend = -1; secPendKind = 0;
            for (int t = 0; t < MAX_TRACKS; t++) if (trk[t].exists) { stopNow(t); rt[t].recState = 0; rt[t].midiRec = false; }
            if (c.a == 1) { beat = 0; lastQ = -1; lastBi = -1; }
            break;
        case OP_BPM: bpm = clampf(c.f1, 20.f, 300.f); if (secOn) { float sc = (secCur >= 0 && sec) ? sec->node[secCur].tempoScale : 1.f; secBaseBpm = bpm / std::max(0.1f, sc); } break;
        case OP_GLOBALQ: globalQ = std::max(0, std::min(8, c.a)); break;
        case OP_METRO: metroOn = c.a != 0; if (c.b == 1) metroVol = c.f1; break;
        case OP_LAUNCH: doLaunch(c.a, c.b, (c.c & 1) != 0, (c.c & 2) != 0); break;
        case OP_RELEASE: doRelease(c.a, c.b); break;
        case OP_STOP_TRACK: if (okT(c.a)) queueStop(c.a); break;
        case OP_STOP_ALL: for (int t = 0; t < MAX_TRACKS; t++) if (trk[t].exists) queueStop(t); break;
        case OP_LAUNCH_SCENE: if (!playing) { playing = true; lastQ = -1; lastBi = -1; } launchScene(c.a, c.b != 0, nullptr); break;
        case OP_TRK_CREATE: case OP_TRK_DELETE: {
            int t = c.a; if (t < 0 || t >= MAX_TRACKS) break;
            for (int s = 0; s < MAX_SCENES; s++) { retire(1, clips[t][s].sample); retire(2, clips[t][s].notes); clips[t][s] = ClipCfg(); }
            retire(3, trk[t].inst); for (auto* f : trk[t].fx) retire(4, f); retire(1, trk[t].recBuf);
            trk[t] = Track(); resetTrackRT(t);
            if (c.op == OP_TRK_CREATE) { trk[t].exists = true; trk[t].type = (uint8_t)c.b; trk[t].parent = c.c; }
            orderDirty = true; clipRev++;
            break;
        }
        case OP_TRK_SET: {
            if (!okT(c.a)) break;
            Track& T = trk[c.a]; float f = c.f1;
            switch (c.b) {
                case 0: T.vol = clampf(f, 0.f, 1.f); break;
                case 1: T.pan = clampf(f, -1.f, 1.f); break;
                case 2: T.sendA = clampf(f, 0.f, 1.f); break;
                case 3: T.sendB = clampf(f, 0.f, 1.f); break;
                case 4: T.active = f > 0.5f; break;
                case 5: T.solo = f > 0.5f; break;
                case 6: T.xf = (uint8_t)clampf(f, 0.f, 2.f); break;
                case 7: T.arm = f > 0.5f; if (!T.arm && rt[c.a].recState) { rt[c.a].recState = 0; rt[c.a].queued = -1; } break;
                case 8: T.monitor = (uint8_t)clampf(f, 0.f, 2.f); break;
                case 9: T.stripType = (uint8_t)clampf(f, 0.f, 2.f); break;
                case 10: T.stripCut = clampf(f, 0.f, 1.f); break;
                case 11: T.stripRes = clampf(f, 0.f, 1.f); break;
                case 12: T.stripDrive = clampf(f, 0.f, 1.f); break;
                case 13: T.parent = (int)f; orderDirty = true; break;
                case 14: T.type = (uint8_t)f; orderDirty = true; break;
                case 15: T.frozen = f > 0.5f; if (T.frozen) { if (T.inst) T.inst->allOff(); rt[c.a].gPrev = 0.f; for (int p = 0; p < 128; p++) rt[c.a].noteHeld[p] = false; } break;
            }
            break;
        }
        case OP_RET_SET: {
            int r = c.a & 1;
            if (c.b == 0) retVol[r] = clampf(c.f1, 0.f, 1.f); else if (c.b >= 1 && c.b <= 3) retP[r][c.b - 1] = clampf(c.f1, 0.f, 1.f);
            break;
        }
        case OP_MASTER_SET:
            switch (c.b) {
                case 0: masterVol = clampf(c.f1, 0.f, 1.f); break;
                case 1: xfPos = clampf(c.f1, 0.f, 1.f); break;
                case 2: limCeil = dbToLin(clampf(c.f1, -12.f, 0.f)); limiter.ceiling = limCeil; break;
                case 3: limOn = c.f1 > 0.5f; break;
                case 4: metroVol = clampf(c.f1, 0.f, 1.f); break;
                case 5: emptyStop = c.f1 > 0.5f; break;
                case 6: recQuant = c.f1 > 0.5f; break;
                case 7: clipOn = c.f1 > 0.5f; break;
                case 8: clipDriveDb = clampf(c.f1, 0.f, 18.f); clipGain = dbToLin(clipDriveDb); break;
            }
            break;
        case OP_SCENE_BPM: if (c.a >= 0 && c.a < MAX_SCENES) sceneBpm[c.a] = c.f1; break;
        case OP_CLIP_SET: {
            if (!okT(c.a) || c.b < 0 || c.b >= MAX_SCENES) break;
            ClipCfg& k = clips[c.a][c.b]; float f = c.f1; int iv = (int)std::lround(f);
            switch (c.c) {
                case 0: k.gainDb = clampf(f, -48.f, 24.f); break;
                case 1: k.transpose = clampf(f, -48.f, 48.f); break;
                case 2: k.loop = f > 0.5f; break;
                case 4: k.warpMode = (uint8_t)std::max(0, std::min(5, iv)); k.reverse = k.reverse; break;
                case 5: k.lenBeats = clampf(f, 0.25f, 32768.f); break;   // до 8192 тактов (> 4 часов при 120 BPM)
                case 6: k.launchMode = (uint8_t)std::max(0, std::min(3, iv)); break;
                case 7: k.legato = (uint8_t)std::max(0, std::min(2, iv)); break;
                case 8: k.launchQ = (uint8_t)std::max(0, std::min(255, iv)); break;
                case 9: k.actA = (uint8_t)std::max(0, std::min(8, iv)); break;
                case 10: k.actB = (uint8_t)std::max(0, std::min(8, iv)); break;
                case 11: k.chance = (uint8_t)std::max(0, std::min(100, iv)); break;
                case 12: k.repeats = (uint8_t)std::max(1, std::min(64, iv)); break;
                case 13: k.releaseAct = (uint8_t)std::max(0, std::min(4, iv)); break;
                case 14: k.startBeat = clampf(f, 0.f, 32768.f); break;
                case 15: k.reverse = f > 0.5f; break;
                case 16: k.srcBpm = clampf(f, 20.f, 420.f); break;
                case 17: k.detune = clampf(f, -50.f, 50.f); break;
                case 18: k.envShape = (uint8_t)std::max(0, std::min(5, iv)); break;
                case 19: k.envDepth = clampf(f, 0.f, 1.f); break;
                case 20: k.loopStart = clampf(f, 0.f, 511.f); break;
                case 21: k.fadeMs = clampf(f, 0.f, 100.f); break;
                case 22: k.fadeInMs = clampf(f, 0.f, 100.f); break;
                case 23: k.loopEnd = clampf(f, 0.f, 32768.f); break;
            }
            break;
        }
        case OP_CLIP_CLEAR: {
            if (!okT(c.a) || c.b < 0 || c.b >= MAX_SCENES) break;
            ClipCfg& k = clips[c.a][c.b];
            if (rt[c.a].playing == c.b) stopNow(c.a);
            retire(1, k.sample); retire(2, k.notes); k = ClipCfg(); clipRev++;
            break;
        }
        case OP_CLIP_PUT: {
            ClipCfg* n = (ClipCfg*)c.ptr;
            if (!n) break;
            if (!okT(c.a) || c.b < 0 || c.b >= MAX_SCENES) { sampleRelease(n->sample); delete n->notes; n->sample = nullptr; n->notes = nullptr; retire(5, n); break; }
            ClipCfg& k = clips[c.a][c.b];
            if (rt[c.a].playing == c.b && k.type != n->type) stopNow(c.a);
            retire(1, k.sample); retire(2, k.notes);
            k = *n; retire(5, n); clipRev++;
            break;
        }
        case OP_INST_SET:
            if (okT(c.a) && trk[c.a].inst) { if (c.b >= 0 && c.b < 16) trk[c.a].inst->p[c.b] = c.f1; else if (c.b >= 16 && c.b < 16 + WTX_N) trk[c.a].inst->setExt(c.b - 16, c.f1); }
            break;
        case OP_INST_TABLE: {
            WTable* w = (WTable*)c.ptr; if (!w) break;
            if (okT(c.a) && trk[c.a].inst && trk[c.a].inst->type == 7) retire(10, trk[c.a].inst->swapTable(c.b, w)); else retire(10, w);
            break;
        }
        case OP_INST_PUT: if (okT(c.a)) { Instrument* o = trk[c.a].inst; trk[c.a].inst = (Instrument*)c.ptr; retire(3, o); } else retire(3, c.ptr); break;
        case OP_NOTE_ON: if (okT(c.a)) { int p = std::max(0, std::min(127, c.b)); trk[c.a].inst ? (void)0 : (void)0; if (trk[c.a].inst) { trk[c.a].inst->noteOn(p, c.c / 127.f); rt[c.a].lastVel = c.c / 127.f; rt[c.a].idle = 0; if (rt[c.a].midiRec) midiNoteOn(c.a, p, c.c); } } break;
        case OP_NOTE_OFF: if (okT(c.a) && trk[c.a].inst) { int p = std::max(0, std::min(127, c.b)); midiNoteOff(c.a, p); } break;
        case OP_ALL_OFF:
            for (int t = 0; t < MAX_TRACKS; t++) if ((c.a < 0 || c.a == t) && trk[t].exists && trk[t].inst) trk[t].inst->allOff();
            break;
        case OP_INST_SAMPLE: {
            SampleData* s = (SampleData*)c.ptr;
            if (okT(c.a) && trk[c.a].inst && (trk[c.a].inst->type == 5 || trk[c.a].inst->type == 7 || trk[c.a].inst->type == 8)) retire(1, trk[c.a].inst->swapSample(s, c.b)); else retire(1, s);
            break;
        }
        case OP_INST_SLICES: {
            SliceSet* sset = (SliceSet*)c.ptr;
            if (okT(c.a) && trk[c.a].inst && trk[c.a].inst->type == 5) retire(7, trk[c.a].inst->swapSlices(sset)); else retire(7, sset);
            break;
        }
        case OP_CLIP_TR: {   // c.a трек, c.b слот; ptr = TrSet (передаётся из UI-потока)
            TrSet* ts = (TrSet*)c.ptr;
            if (okT(c.a) && c.b >= 0 && c.b < MAX_SCENES && ts) { ClipCfg& cl = clips[c.a][c.b]; cl.nTr = (uint8_t)std::min(64, ts->n); for (int i = 0; i < cl.nTr; i++) cl.tr[i] = ts->p[i]; }
            retire(9, ts); break;
        }
        case OP_MIDI_REC: if (okT(c.a)) rt[c.a].midiRec = c.b != 0; break;
        case OP_FX_PUT:
            if (okT(c.a) && c.b >= 0 && c.b < FX_SLOTS) { Effect* o = trk[c.a].fx[c.b]; trk[c.a].fx[c.b] = (Effect*)c.ptr; retire(4, o); } else retire(4, c.ptr);
            break;
        case OP_FX_SET: if (okT(c.a) && c.b >= 0 && c.b < FX_SLOTS && trk[c.a].fx[c.b] && c.c >= 0 && c.c < 8) trk[c.a].fx[c.b]->p[c.c] = c.f1; break;
        case OP_FX_EXT: if (okT(c.a) && c.b >= 0 && c.b < FX_SLOTS && trk[c.a].fx[c.b] && c.c >= 0 && c.c < 160) trk[c.a].fx[c.b]->setExt(c.c, c.f1); break;
        case OP_FX_BYPASS: if (okT(c.a) && c.b >= 0 && c.b < FX_SLOTS) trk[c.a].fxOn[c.b] = c.c == 0; break;
        case OP_MOD_SET: {
            if (!okT(c.a) || c.b < 0 || c.b >= MOD_SLOTS) break;
            ModSlot& m = trk[c.a].mod[c.b];
            switch (c.c) {
                case 0: m.type = (uint8_t)c.f1; break; case 1: m.rate = c.f1; break; case 2: m.shape = (uint8_t)c.f1; break;
                case 3: m.sync = c.f1 > 0.5f; break; case 4: m.value = c.f1; break;
                default: if (c.c >= 10 && c.c < 18) m.steps[c.c - 10] = c.f1;
            }
            break;
        }
        case OP_ROUTE_SET: {
            if (!okT(c.a) || c.b < 0 || c.b >= MOD_ROUTES) break;
            Route& r = trk[c.a].route[c.b];
            r.src = c.c & 3; r.tgt = (c.c >> 2) & 7; r.slot = (c.c >> 5) & 3; r.param = (c.c >> 7) & 15; r.amount = c.f1;
            trk[c.a].hadMods = true;
            break;
        }
        case OP_ROUTE_CLEAR: if (okT(c.a) && c.b >= 0 && c.b < MOD_ROUTES) { trk[c.a].route[c.b] = Route(); trk[c.a].hadMods = true; } break;
        case OP_WARP_MK:   // c.a трек, c.b слот; c.c = индекс маркера (f1 = доля клипа, f2 = доля исходника) или 255: f1 = количество
            if (okT(c.a) && c.b >= 0 && c.b < MAX_SCENES) {
                ClipCfg& cl = clips[c.a][c.b];
                if (c.c == 255) cl.nMk = (uint8_t)std::max(0, std::min(16, (int)c.f1));
                else if (c.c >= 0 && c.c < 16) { cl.mk[c.c][0] = c.f1; cl.mk[c.c][1] = c.f2; }
            }
            break;
        case OP_SEC_PUT: case OP_SEC_ON: case OP_SEC_LAUNCH: case OP_SEC_QUEUE: case OP_SEC_BRANCH: case OP_SEC_FILL: case OP_SEC_STOP: secCommand(c); break;
        case OP_ARR_PUT: { Arr* o = arr; arr = (Arr*)c.ptr; retire(6, o); arrPrev = -1.0; break; }
        case OP_ARR_ON: arrOn = c.a != 0; arrPrev = -1.0; if (arrOn) secOn = false; break;
        case OP_ARR_REC: arrRec = c.a != 0; if (arrRec) arrOn = false; break;
        case OP_SEEK:
            beat = std::max(0.0, (double)c.f1); lastQ = -1; lastBi = -1; arrPrev = -1.0;
            for (int t = 0; t < MAX_TRACKS; t++) if (trk[t].exists) stopNow(t);
            break;
        case OP_REC_BUF: if (okT(c.a)) { SampleData* o = trk[c.a].recBuf; trk[c.a].recBuf = (SampleData*)c.ptr; retire(1, o); } else retire(1, c.ptr); break;
    }
}

// ------------------------------------------------------------------ структура / solo
void Engine::rebuildOrder() {
    orderDirty = false; nOrder = 0;
    int depth[MAX_TRACKS], maxD = 0;
    for (int t = 0; t < MAX_TRACKS; t++) {
        Track& T = trk[t]; depth[t] = 0;
        if (!T.exists) continue;
        if (T.parent == t || T.parent >= MAX_TRACKS || (T.parent >= 0 && (!trk[T.parent].exists || trk[T.parent].type != TT_GROUP))) T.parent = -1;
        if (T.type == TT_GROUP && false) continue;
    }
    for (int t = 0; t < MAX_TRACKS; t++) {
        if (!trk[t].exists) continue;
        int d = 0, p = trk[t].parent;
        while (p >= 0 && d < 16) { d++; p = trk[p].parent; }
        if (d >= 16) { trk[t].parent = -1; d = 0; }
        depth[t] = d; trk[t].depth = d; maxD = std::max(maxD, d);
    }
    for (int d = maxD; d >= 0; d--) for (int t = 0; t < MAX_TRACKS; t++) if (trk[t].exists && depth[t] == d) order[nOrder++] = t;
}

void Engine::computeAudible() {
    bool any = false;
    for (int i = 0; i < nOrder; i++) if (trk[order[i]].solo) { any = true; break; }
    for (int i = 0; i < nOrder; i++) rt[order[i]].audible = !any;
    if (!any) return;
    for (int i = 0; i < nOrder; i++) {
        int t = order[i]; if (!trk[t].solo) continue;
        rt[t].audible = true;
        for (int p = trk[t].parent, g = 0; p >= 0 && g < 16; p = trk[p].parent, g++) rt[p].audible = true;   // предки
        // потомки соло-группы
        if (trk[t].type == TT_GROUP) for (int k = 0; k < nOrder; k++) {
            int c = order[k]; for (int p = trk[c].parent, g = 0; p >= 0 && g < 16; p = trk[p].parent, g++) if (p == t) { rt[c].audible = true; break; }
        }
    }
}

// ------------------------------------------------------------------ запуск клипов
int Engine::unitFor(int t, bool stop) const {
    const TrackRT& R = rt[t];
    if (!stop && R.queued >= 0 && R.queued < MAX_SCENES) { uint8_t q = clips[t][R.queued].launchQ; if (q != 255) return Q_UNITS[std::min<int>(q, 8)]; }
    return Q_UNITS[globalQ];
}

void Engine::queueStop(int t) {
    TrackRT& R = rt[t];
    if (R.playing < 0 && R.recState == 0) { R.queued = -1; return; }
    R.queued = -2; R.qNow = !playing; R.qAlt = R.qRec = false;
}

void Engine::doLaunch(int t, int slot, bool alt, bool rec) {
    if (t < 0 || t >= MAX_TRACKS || !trk[t].exists || slot < 0 || slot >= MAX_SCENES) return;
    Track& T = trk[t]; TrackRT& R = rt[t];
    if (T.type == TT_GROUP) return;
    bool wasStopped = !playing;
    if (!playing) { playing = true; lastQ = -1; lastBi = -1; }
    ClipCfg& c = clips[t][slot];
    if (c.type == 0) {
        if (R.recState == 2 && R.recSlot == slot) { R.queued = -3; R.qNow = false; return; }       // остановить запись
        if (T.arm && T.type == TT_AUDIO && T.recBuf && R.recState == 0) { R.queued = slot; R.qRec = true; R.qAlt = false; R.qNow = wasStopped; R.recSlot = slot; R.recState = 1; return; }
        queueStop(t);
        return;
    }
    if (R.playing == slot && c.launchMode == LM_TOGGLE && !alt) { queueStop(t); return; }
    R.queued = slot; R.qAlt = alt; R.qRec = rec; R.qNow = alt || wasStopped; R.held = true;
}

void Engine::doRelease(int t, int slot) {
    if (t < 0 || t >= MAX_TRACKS || !trk[t].exists || slot < 0 || slot >= MAX_SCENES) return;
    TrackRT& R = rt[t]; ClipCfg& c = clips[t][slot];
    R.held = false;
    if (R.queued == slot && R.playing != slot && c.launchMode == LM_GATE) { R.queued = -1; return; }   // отпустили до старта
    if (R.playing != slot) return;
    int act = c.releaseAct;
    if (act == REL_NONE && c.launchMode == LM_GATE) act = REL_STOP;
    if (act == REL_NONE && R.altLaunched) act = REL_RETURN;
    bool imm = R.altLaunched;
    switch (act) {
        case REL_STOP: if (imm) stopNow(t); else queueStop(t); break;
        case REL_RETURN: if (R.prev >= 0 && clips[t][R.prev].type != 0) { int p = R.prev; R.prev = -1; startClip(t, p, LG_SYNCED); } else if (imm) stopNow(t); else queueStop(t); break;
        case REL_NEXT: case REL_PREV: { int tg = pickTarget(t, slot, act == REL_NEXT ? ACT_NEXT : ACT_PREV); if (tg >= 0) { R.queued = tg; R.qNow = imm; R.qAlt = false; } break; }
    }
    R.altLaunched = false;
}

void Engine::startClip(int t, int slot, int legato) {
    TrackRT& R = rt[t]; ClipCfg& c = clips[t][slot];
    if (c.type == 0) return;
    releaseMidi(t);
    double nb = 0.0, len = std::max(0.25f, c.lenBeats);
    if (R.playing >= 0 && legato == LG_CONTINUE) nb = std::fmod(R.clipBeat, len);
    else if (legato == LG_SYNCED) nb = std::fmod(beat, len);
    R.playing = slot; R.clipBeat = nb; R.loops = 0; R.xfN = 0; R.rdPos = -1.0;
    if (arrRec && playing) { ArrEv e{t, slot, (float)beat}; arrEv.push(e); }
    R.fadeIn = (legato == LG_OFF) ? 0.f : 1.f;
    R.fiG = (legato == LG_OFF && c.type == 1 && c.fadeInMs > 0.f) ? 0.f : 1.f;   // линейный Fade In клипа
    R.ws = warp::State();
    if (c.type == 2) { for (int i = 0; i < 128; i++) { R.noteHeld[i] = false; R.noteOff[i] = 0.f; } }
}

void Engine::stopNow(int t) {
    TrackRT& R = rt[t];
    releaseMidi(t);
    if (arrRec && R.playing >= 0) { ArrEv e{t, -1, (float)beat}; arrEv.push(e); }
    R.playing = -1; R.queued = -1; R.loops = 0; R.held = false; R.altLaunched = false; R.rdPos = -1.0;
    R.qAlt = R.qRec = R.qNow = false;
    if (R.recState == 1) R.recState = 0;
}

void Engine::releaseMidi(int t) {
    TrackRT& R = rt[t]; Track& T = trk[t];
    if (!T.inst) return;
    for (int i = 0; i < 128; i++) if (R.noteHeld[i]) { T.inst->noteOff(i); R.noteHeld[i] = false; }
}

int Engine::pickTarget(int t, int cur, int act) {
    int idx[MAX_SCENES], n = 0;
    for (int s = 0; s < MAX_SCENES; s++) if (clips[t][s].type != 0) idx[n++] = s;
    if (n == 0) return -1;
    int pos = 0; for (int i = 0; i < n; i++) if (idx[i] == cur) pos = i;
    switch (act) {
        case ACT_NEXT: return idx[(pos + 1) % n];
        case ACT_PREV: return idx[(pos + n - 1) % n];
        case ACT_FIRST: return idx[0];
        case ACT_LAST: return idx[n - 1];
        case ACT_ANY: return idx[(int)(rng.uni() * n) % n];
        case ACT_OTHER: if (n == 1) return idx[0]; { int k = (int)(rng.uni() * (n - 1)) % (n - 1); return idx[k >= pos ? k + 1 : k]; }
        default: return cur;
    }
}

// конец петли клипа. true = воспроизведение продолжается (тот же или новый клип)
bool Engine::handleWrap(int t) {
    TrackRT& R = rt[t]; ClipCfg& c = clips[t][R.playing];
    R.loops++;
    int act = ACT_NONE;
    if ((c.actA || c.actB) && R.loops >= c.repeats) act = (rng.uni() * 100.f < (float)c.chance) ? c.actA : c.actB;
    if (act == ACT_STOP) { stopNow(t); return false; }
    if (act != ACT_NONE) {
        int tg = pickTarget(t, R.playing, act);
        if (act == ACT_AGAIN || tg == R.playing) { R.loops = 0; }
        else if (tg >= 0) { startClip(t, tg, LG_OFF); R.fadeIn = 1.f; return true; }
    }
    if (!c.loop) { stopNow(t); return false; }
    double len = clipEndBeat(c);   // конец петли: Loop End внутри клипа или конец клипа
    const double ls = ((c.type == 1 && !c.reverse) || c.type == 2) ? std::min<double>(std::max(0.f, c.loopStart), len - 0.25) : 0.0;   // Loop Start: возврат не в 0, а в точку петли
    const double span = len - ls; double x = R.clipBeat - ls;
    if (x >= span - 1e-9) { x -= span * std::floor((x + 1e-9) / span); if (x < 0.0) x = 0.0; }   // допуск: позиция чуть меньше конца (ошибка округления) тоже считается концом петли
    R.clipBeat = ls + x;
    return true;
}

void Engine::launchScene(int s, bool immediate, const bool* mask) {
    if (s < 0 || s >= MAX_SCENES) return;
    if (sceneBpm[s] > 20.f) bpm = sceneBpm[s];
    for (int t = 0; t < MAX_TRACKS; t++) {
        if (!trk[t].exists || trk[t].type == TT_GROUP) continue;
        if (mask && !mask[t]) continue;
        if (clips[t][s].type != 0) {
            if (immediate) startClip(t, s, LG_OFF); else doLaunch(t, s, false, false);
        } else if (emptyStop) {
            if (immediate) stopNow(t); else queueStop(t);
        }
    }
}

void Engine::fireQuant(long long q) {
    for (int t = 0; t < MAX_TRACKS; t++) {
        if (!trk[t].exists) continue;
        TrackRT& R = rt[t];
        if (R.queued != -1) {
            int qd = R.queued, u = unitFor(t, qd < 0);
            bool go = R.qNow || u == 0 || (q >= 0 && (q % u) == 0);
            if (!go) continue;
            if (qd == -2) stopNow(t);
            else if (qd == -3) finalizeRec(t);
            else if (qd >= 0 && qd < MAX_SCENES) {
                ClipCfg& c = clips[t][qd];
                if (R.qRec && c.type == 0 && R.recState == 1) {
                    stopNow(t); R.recState = 2; R.recSlot = qd; R.recPos = 0; R.recBeats = 0; R.recBpm = bpm;
                } else if (c.type != 0) {
                    int lg = R.qAlt ? LG_SYNCED : c.legato;
                    if (R.qAlt && R.playing >= 0 && R.playing != qd) R.prev = R.playing;
                    bool alt = R.qAlt; bool rec = R.qRec;
                    startClip(t, qd, lg); R.altLaunched = alt;
                    if (c.type == 2 && rec) R.midiRec = true;
                }
            }
            R.queued = -1; R.qAlt = R.qRec = R.qNow = false;
        } else if (R.held && R.playing >= 0 && clips[t][R.playing].launchMode == LM_REPEAT && q >= 0) {
            int u = unitFor(t, true); if (u > 0 && (q % u) == 0) startClip(t, R.playing, LG_OFF);
        }
    }
}

void Engine::finalizeRec(int t) {
    TrackRT& R = rt[t]; Track& T = trk[t];
    int slot = R.recSlot;
    if (R.recState == 0 || !T.recBuf || slot < 0 || slot >= MAX_SCENES || R.recPos < SR / 20) { R.recState = 0; return; }
    double beatsRec = R.recBeats, len;
    if (globalQ >= 3) len = std::max(1.0, std::round(beatsRec)); else len = std::max(1.0, std::round(beatsRec * 4.0) / 4.0);
    ClipCfg nc; nc.type = 1; nc.sample = T.recBuf; nc.lenBeats = (float)len; nc.srcBpm = (float)(60.0 * len * SR / std::max(1, R.recPos));
    nc.sample->frames = R.recPos; nc.warpMode = WM_COMPLEX;
    T.recBuf = nullptr;
    retire(1, clips[t][slot].sample); retire(2, clips[t][slot].notes);
    clips[t][slot] = nc;
    R.recState = 0; clipRev++;
    startClip(t, slot, LG_OFF); R.fadeIn = 1.f;
}

// ------------------------------------------------------------------ MIDI live
void Engine::midiNoteOn(int t, int pitch, int vel) {
    TrackRT& R = rt[t];
    if (R.playing < 0) return;
    ClipCfg& c = clips[t][R.playing];
    if (c.type != 2 || !c.notes) return;
    double L = std::max(0.25f, c.lenBeats), pos = std::fmod(R.clipBeat, L), q = pos;
    if (recQuant) { q = std::round(pos * 4.0) / 4.0; if (q > pos) q = pos; if (q >= L) q = 0; }
    int idx = c.notes->count.load();
    if (idx >= MAX_NOTES) return;
    c.notes->n[idx] = NoteEv{(float)(q + c.startBeat), 0.25f, (uint8_t)pitch, (uint8_t)std::max(1, std::min(127, vel))};
    R.recIdx[pitch] = idx;
    c.notes->count.store(idx + 1, std::memory_order_release);
}

void Engine::midiNoteOff(int t, int pitch) {
    TrackRT& R = rt[t];
    if (trk[t].inst) trk[t].inst->noteOff(pitch);
    int idx = R.recIdx[pitch];
    if (idx >= 0 && R.playing >= 0) {
        ClipCfg& c = clips[t][R.playing];
        if (c.type == 2 && c.notes && idx < c.notes->count.load()) {
            double L = std::max(0.25f, c.lenBeats), pos = std::fmod(R.clipBeat, L);
            double len = pos + c.startBeat - c.notes->n[idx].start; if (len < 0) len += L;
            c.notes->n[idx].len = (float)std::max(0.0625, len);
        }
    }
    R.recIdx[pitch] = -1;
}

// ------------------------------------------------------------------ главный цикл
void Engine::process(float* out, int frames, const float* in, int inCh) {
    streamTick.fetch_add(1, std::memory_order_relaxed);
    enableFlushToZero();   // вызывается из аудио-потока: субнормальные числа -> 0
    if (offline.load()) { std::memset(out, 0, sizeof(float) * 2 * frames); return; }
    busy.store(true);
    if (offline.load()) { busy.store(false); std::memset(out, 0, sizeof(float) * 2 * frames); return; }
    auto t0 = std::chrono::steady_clock::now();
    runFrames(out, frames, in, inCh);
    scrubOutput(out, frames);
    double el = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    float load = (float)(el / (frames / (double)SR));
    cpu.store(cpu.load() * 0.9f + load * 0.1f);
    if (load > cpuPeak.load(std::memory_order_relaxed)) cpuPeak.store(load, std::memory_order_relaxed);
    if (load > 0.7f) slowCalls.fetch_add(1, std::memory_order_relaxed);
    lastFrames.store(frames, std::memory_order_relaxed);
    busy.store(false);
}

/** Последняя линия защиты выхода (аудио-поток, без аллокаций): NaN/Inf в обратной связи фильтров, ревербератора или дилея
 *  остаются там навсегда и дают тишину или шум. Находим их, обнуляем блок и сбрасываем состояние эффектов.
 *  Остальное жёстко ограничивается диапазоном [-1, 1], чтобы драйвер не получил перегруженный сигнал. */
void Engine::scrubOutput(float* out, int frames) {
    bool bad = false;
    for (int i = 0, n = frames * 2; i < n; i++) {
        float v = out[i];
        if (!(v == v) || v > 1e6f || v < -1e6f) { bad = true; break; }
        out[i] = v > 1.f ? 1.f : (v < -1.f ? -1.f : v);
    }
    if (bad) {
        std::memset(out, 0, sizeof(float) * 2 * frames);
        resetAllFx();
        scrubCount.fetch_add(1, std::memory_order_relaxed);
    }
}

void Engine::runFrames(float* out, int frames, const float* in, int inCh) {
    Cmd cm;
    while (cmds.pop(cm)) applyCmd(cm);
    if (orderDirty) rebuildOrder();
    int done = 0;
    float inL[CHUNK], inR[CHUNK], oL[CHUNK], oR[CHUNK];
    while (done < frames) {
        int n = std::min(CHUNK, frames - done);
        if (playing) {
            double fpb = 60.0 * SR / bpm, pos = beat * 4.0, frac = pos - std::floor(pos + 1e-9);
            double toNext = frac < 1e-9 ? 1.0 : 1.0 - frac;
            int fr = (int)std::ceil(toNext * 0.25 * fpb - 1e-6); if (fr < 1) fr = 1;
            n = std::min(n, fr);
        }
        for (int i = 0; i < n; i++) {
            if (in && inCh >= 1) { inL[i] = in[(done + i) * inCh]; inR[i] = inCh >= 2 ? in[(done + i) * inCh + 1] : inL[i]; }
            else inL[i] = inR[i] = 0.f;
        }
        if (in) { float pk = 0; for (int i = 0; i < n; i++) pk = std::max(pk, std::fabs(inL[i])); if (pk > inPeak.load()) inPeak.store(pk); }
        processChunk(n, inL, inR, oL, oR);
        if (out) for (int i = 0; i < n; i++) { out[(done + i) * 2] = oL[i]; out[(done + i) * 2 + 1] = oR[i]; }
        if (capOut) {
            if (capTrack >= 0) for (int i = 0; i < n; i++) { capOut[(done + i) * 2] = capBufL[i]; capOut[(done + i) * 2 + 1] = capBufR[i]; }
            else for (int i = 0; i < n; i++) { capOut[(done + i) * 2] = oL[i]; capOut[(done + i) * 2 + 1] = oR[i]; }
        }
        done += n;
    }
}

void Engine::processChunk(int n, const float* inL, const float* inR, float* outL, float* outR) {
    bool off = offline.load();
    if (playing && sec && secOn) { double b1s = beat + (double)n * bpm / (60.0 * SR); sectionStep(beat, b1s); }
    if (playing && arr && arrOn && !arrRec) { double b1 = beat + (double)n * bpm / (60.0 * SR); arrangementStep(beat, b1); applyAutomation(beat); }
    if (playing) {
        long long q = (long long)std::floor(beat * 4.0 + 1e-6);
        bool cross = q != lastQ; lastQ = q;
        fireQuant(cross ? q : -1);
        long long bi = (long long)std::floor(beat + 1e-6);
        if (bi != lastBi) { lastBi = bi; if (metroOn && !off) { clickEnv = 1.f; clickPh = 0.f; clickHz = (bi % 4 == 0) ? 1600.f : 1000.f; } }
    }
    for (int i = 0; i < nOrder; i++) { int t = order[i]; std::memset(tbL[t], 0, sizeof(float) * n); std::memset(tbR[t], 0, sizeof(float) * n); }
    for (int k = 0; k < 2; k++) { std::memset(retL[k], 0, sizeof(float) * n); std::memset(retR[k], 0, sizeof(float) * n); }
    std::memset(mixL, 0, sizeof(float) * n); std::memset(mixR, 0, sizeof(float) * n);
    for (int i = 0; i < nOrder; i++) updateMods(order[i], n);
    for (int k = 0; k < 2; k++) for (int t = 0; t < MAX_TRACKS; t++) scNeed[k][t] = false;
    for (int i = 0; i < nOrder; i++) { const Track& Tq = trk[order[i]]; for (int s = 0; s < FX_SLOTS; s++) if (Tq.fx[s] && Tq.fxOn[s] && Tq.fx[s]->type == 1 && Tq.fx[s]->x[0] >= 1.f) { int src = (int)Tq.fx[s]->x[0] - 1; if (src >= 0 && src < MAX_TRACKS && src != order[i]) scNeed[Tq.fx[s]->x[1] > 0.5f ? 1 : 0][src] = true; } }
    computeAudible();
    for (int i = 0; i < nOrder; i++) {
        int t = order[i]; if (renderMaskOn && !renderMask[t]) continue;
        const Track& T = trk[t]; TrackRT& R = rt[t];
        if (T.type != TT_GROUP && t != capTrack) {   // обрабатываем только активные дорожки
            bool act = R.playing >= 0 || R.queued >= 0 || R.recState != 0 || R.midiRec || R.envF > 1e-5f ||
                       (T.type == TT_AUDIO && (T.monitor == 0 || (T.monitor == 1 && T.arm)));
            if (act) R.idle = 0; else if (R.idle < IDLE_CHUNKS) R.idle++; else {
                for (int k = 0; k < 2; k++) if (scNeed[k][t]) { std::memset(scBuf[k][0][t], 0, sizeof(float) * CHUNK); std::memset(scBuf[k][1][t], 0, sizeof(float) * CHUNK); }
                continue;
            }
        }
        processTrack(t, n, inL, inR);
    }

    bool skipRet = renderMaskOn && capTrack >= 0;
    if (!skipRet) {
        float gA = faderToGain(retVol[0]), gB = faderToGain(retVol[1]);
        reverb.room = 0.6f + retP[0][0] * 0.38f; reverb.damp = retP[0][1] * 0.8f; reverb.width = 1.f;
        float dt = DLY_BEATS[pick(retP[1][0], 7)] * (float)(60.0 * SR / bpm);
        float fb = retP[1][1] * 0.92f, tone = 0.05f + retP[1][2] * 0.9f;
        float pa = 0, pb = 0, qa = 0, qb = 0;
        for (int i = 0; i < n; i++) {
            float a, b, c, d;
            reverb.proc(retL[0][i], retR[0][i], a, b);
            pingpong.proc(retL[1][i], retR[1][i], dt, fb, tone, 1.f, c, d);
            a *= gA; b *= gA; c *= gB; d *= gB;
            mixL[i] += a + c; mixR[i] += b + d;
            pa = std::max(pa, std::fabs(a)); pb = std::max(pb, std::fabs(b)); qa = std::max(qa, std::fabs(c)); qb = std::max(qb, std::fabs(d));
        }
        mtrR[0] = std::max(mtrR[0].load(), pa); mtrR[1] = std::max(mtrR[1].load(), pb);
        mtrR[2] = std::max(mtrR[2].load(), qa); mtrR[3] = std::max(mtrR[3].load(), qb);
    }
    float mg = faderToGain(masterVol), pl = 0, pr = 0;
    for (int i = 0; i < n; i++) {
        float l = mixL[i] * mg, r = mixR[i] * mg;
        if (clickEnv > 0.0005f && !off) {
            float cs = std::sin(TWO_PI_F * clickPh) * clickEnv * metroVol * 0.5f; clickPh += clickHz / SR; if (clickPh >= 1.f) clickPh -= 1.f;
            clickEnv *= 0.9985f; l += cs; r += cs;
        }
        if (clipOn) {   // мастер-клиппер: линейно до 0.8, дальше мягкое колено к 1.0 (tanh), перед лимитером
            auto sc = [](float x) { float ax = std::fabs(x); if (ax <= 0.8f) return x; float y = 0.8f + 0.2f * std::tanh((ax - 0.8f) * 5.f); return x < 0.f ? -y : y; };
            l = sc(l * clipGain); r = sc(r * clipGain);
        }
        if (limOn) limiter.proc(l, r); else { l = clampf(l, -1.f, 1.f); r = clampf(r, -1.f, 1.f); }
        outL[i] = l; outR[i] = r; pl = std::max(pl, std::fabs(l)); pr = std::max(pr, std::fabs(r));
    }
    if (!off && analyzerOn.load(std::memory_order_relaxed)) an.push(outL, outR, n);
    mtrM[0] = std::max(mtrM[0].load(), pl); mtrM[1] = std::max(mtrM[1].load(), pr);
    if (playing) beat += (double)n * bpm / (60.0 * SR);
}

// ------------------------------------------------------------------ UI-хелперы
void Engine::snapshot(float* o) {
    drainRetired();
    for (int i = 0; i < SNAP_SIZE; i++) o[i] = 0.f;
    o[0] = (float)beat; o[1] = (float)bpm; o[2] = playing ? 1.f : 0.f; o[3] = metroOn ? 1.f : 0.f;
    o[4] = mtrM[0].exchange(0.f); o[5] = mtrM[1].exchange(0.f);
    for (int i = 0; i < 4; i++) o[6 + i] = mtrR[i].exchange(0.f);
    o[10] = (float)clipRev.load(); o[11] = progress.load(); o[12] = cpu.load(); o[13] = (float)sceneCount; o[14] = (float)globalQ; o[15] = inPeak.exchange(0.f);
    for (int t = 0; t < MAX_TRACKS; t++) {
        float* p = o + SNAP_HDR + t * SNAP_TRK; const TrackRT& R = rt[t];
        p[0] = mtr[t][0].exchange(0.f); p[1] = mtr[t][1].exchange(0.f);
        p[2] = (float)R.playing; p[3] = (float)R.queued;
        float pr = 0.f; if (R.playing >= 0) { float L = std::max(0.25f, clips[t][R.playing].lenBeats); pr = (float)(std::fmod(R.clipBeat, (double)L) / L); }
        p[4] = pr;
        p[5] = (float)R.recState + (trk[t].recBuf ? 10.f : 0.f) + (R.midiRec ? 20.f : 0.f);
        p[6] = R.recState ? (float)R.recSlot : -1.f; p[7] = trk[t].mod[0].out;
        p[8] = (float)R.loops;   // число завершённых проходов петли (для счётчика ×N в Session)
    }
}

ClipCfg* Engine::newCfgFrom(int t, int s) {
    ClipCfg* n = new ClipCfg(clips[t][s]);
    if (n->sample) n->sample->refs++;
    if (n->notes) {
        NoteList* nl = new NoteList(); int cnt = std::min(MAX_NOTES, n->notes->count.load());
        std::memcpy(nl->n, n->notes->n, sizeof(NoteEv) * cnt); nl->count.store(cnt); n->notes = nl;
    }
    return n;
}

static SampleData* makeSample(const float* in, int frames, int ch, int rate) {
    if (frames < 4 || ch < 1) return nullptr;
    double ratio = (double)rate / SR; int outN = rate == SR ? frames : (int)std::floor(frames / ratio);
    SampleData* sd = new SampleData(outN, ch >= 2);
    auto at = [&](int i, int c) { i = std::max(0, std::min(frames - 1, i)); return in[i * ch + c]; };
    for (int i = 0; i < outN; i++) {
        if (rate == SR) { sd->l[i] = at(i, 0); if (ch >= 2) sd->r[i] = at(i, 1); continue; }
        double pos = i * ratio; int i0 = (int)pos; float t = (float)(pos - i0);
        sd->l[i] = hermite(at(i0 - 1, 0), at(i0, 0), at(i0 + 1, 0), at(i0 + 2, 0), t);
        if (ch >= 2) sd->r[i] = hermite(at(i0 - 1, 1), at(i0, 1), at(i0 + 1, 1), at(i0 + 2, 1), t);
    }
    return sd;
}

// Транзиенты исходника (кадры). Секция Beats возвращает фазу окна WSOLA на каждую атаку.
static void findTransients(const SampleData* sd, double framesPerBeat, float sens, TrSet& out) {
    std::vector<int> v = slicer::slice(sd->l, sd->r == sd->l ? nullptr : sd->r, sd->frames, SR, slicer::TRANSIENT, 0, (float)framesPerBeat, sens);
    slicer::refine(sd->l, sd->r == sd->l ? nullptr : sd->r, sd->frames, v);
    out.n = std::min(64, (int)v.size()); for (int i = 0; i < out.n; i++) out.p[i] = (float)v[i];
}
bool Engine::setClipStream(int t, int s, const char* pathL, const char* pathR, int frames, float bars) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    SampleData* sd = makeMappedSample(pathL, pathR, frames); if (!sd) return false;
    stream.tick = &streamTick; stream.add(sd);
    ClipCfg* cfg = new ClipCfg(); cfg->type = 1; cfg->sample = sd;
    double sec = sd->frames / (double)SR;
    double b = bars > 0.f ? bars : std::max(1.0, std::round((sec * bpm / 60.0) / 4.0));
    cfg->lenBeats = (float)(b * 4.0); cfg->srcBpm = (float)(60.0 * cfg->lenBeats / sec); cfg->nTr = 0;   // транзиенты для потоковых клипов не ищем (не читаем весь файл)
    cmd(OP_CLIP_PUT, t, s, 0, 0, 0, cfg);
    return true;
}
bool Engine::setClipAudio(int t, int s, const float* in, int frames, int ch, int rate, float bars) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    SampleData* sd = makeSample(in, frames, ch, rate);
    if (!sd) return false;
    ClipCfg* cfg = new ClipCfg();
    cfg->type = 1; cfg->sample = sd;
    double sec = sd->frames / (double)SR, b;
    if (bars > 0.f) b = bars;
    else if (sec > 30.0) b = std::max(1.0, std::round((sec * bpm / 60.0) / 4.0));   // длинные треки и акапеллы: реальная длина в тактах по BPM проекта, без потолка в 16 тактов
    else {
        static const double C[5] = {1, 2, 4, 8, 16}; double est = sec / 2.0, best = 1e9; b = 1;
        for (double cand : C) { double d = std::fabs(std::log(std::max(est, 1e-3) / cand)); if (d < best) { best = d; b = cand; } }
    }
    cfg->lenBeats = (float)(b * 4.0); cfg->srcBpm = (float)(60.0 * cfg->lenBeats / sec);
    { TrSet ts; findTransients(sd, 60.0 * SR / std::max(20.f, cfg->srcBpm), 0.5f, ts); cfg->nTr = (uint8_t)ts.n; for (int i = 0; i < ts.n; i++) cfg->tr[i] = ts.p[i]; }
    cmd(OP_CLIP_PUT, t, s, 0, 0, 0, cfg);
    return true;
}

// Копия области исходника [a, a+L) кадров, недостающее дополняется тишиной; copies раз подряд.
static SampleData* regionCopy(const SampleData* sd, long a, long L, int copies) {
    SampleData* o = new SampleData((int)(L * copies), sd->r != sd->l);
    for (int c = 0; c < copies; c++) for (long i = 0; i < L; i++) {
        long k = a + i; float vl = (k >= 0 && k < sd->frames) ? sd->l[k] : 0.f, vr = (k >= 0 && k < sd->frames) ? sd->r[k] : 0.f;
        o->l[c * L + i] = vl; if (o->r != o->l) o->r[c * L + i] = vr;
    }
    return o;
}
bool Engine::swapClips(int t, int s, int t2, int s2) {
    auto ok = [](int a, int b) { return a >= 0 && a < MAX_TRACKS && b >= 0 && b < MAX_SCENES; };
    if (!ok(t, s) || !ok(t2, s2) || (t == t2 && s == s2)) return false;
    ClipCfg* a = newCfgFrom(t, s); ClipCfg* b = newCfgFrom(t2, s2);
    cmd(OP_CLIP_PUT, t2, s2, 0, 0, 0, a); cmd(OP_CLIP_PUT, t, s, 0, 0, 0, b); return true;
}
bool Engine::cropClip(int t, int s) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    const ClipCfg& c0 = clips[t][s];
    if (c0.type == 2 && c0.notes) {   // MIDI: оставляем ноты, начинающиеся в Start..Start+Length, сдвигаем к 0 и укорачиваем выступающие за конец
        ClipCfg* n = newCfgFrom(t, s); if (!n || !n->notes) { delete n; return false; }
        const float a0 = c0.startBeat, L0 = std::max(0.25f, c0.lenBeats); int cnt = n->notes->count.load(), out = 0;
        for (int i = 0; i < cnt; i++) {
            NoteEv e = n->notes->n[i]; if (e.start < a0 - 1e-4f || e.start >= a0 + L0 - 1e-4f) continue;
            e.start -= a0; e.len = std::max(0.0625f, std::min(e.len, L0 - e.start)); n->notes->n[out++] = e;
        }
        n->notes->count.store(out); n->startBeat = 0.f; n->lenBeats = L0; cmd(OP_CLIP_PUT, t, s, 0, 0, 0, n); return true;
    }
    const ClipCfg& c = clips[t][s]; if (c.type != 1 || !c.sample) return false;
    double fpb = 60.0 * SR / std::max(20.f, c.srcBpm); long a = std::lround(c.startBeat * fpb), L = std::lround(c.lenBeats * fpb); if (L < 64) return false;
    SampleData* sd = regionCopy(c.sample, a, L, 1); ClipCfg* n = newCfgFrom(t, s);
    sampleRelease(n->sample); n->sample = sd; n->startBeat = 0.f; n->nMk = 0;
    { TrSet ts; findTransients(sd, fpb, 0.5f, ts); n->nTr = (uint8_t)ts.n; for (int i = 0; i < ts.n; i++) n->tr[i] = ts.p[i]; }
    cmd(OP_CLIP_PUT, t, s, 0, 0, 0, n); return true;
}
bool Engine::duplicateLoop(int t, int s) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    const ClipCfg& c = clips[t][s]; if (c.type == 0 || c.lenBeats * 2.f > 4096.f) return false;
    ClipCfg* n = newCfgFrom(t, s);
    if (c.type == 1 && c.sample) {
        double fpb = 60.0 * SR / std::max(20.f, c.srcBpm); long a = std::lround(c.startBeat * fpb), L = std::lround(c.lenBeats * fpb); if (L < 64) { delete n; return false; }
        SampleData* sd = regionCopy(c.sample, a, L, 2); sampleRelease(n->sample); n->sample = sd; n->startBeat = 0.f; n->nMk = 0;
        TrSet ts; findTransients(sd, fpb, 0.5f, ts); n->nTr = (uint8_t)ts.n; for (int i = 0; i < ts.n; i++) n->tr[i] = ts.p[i];
    } else if (c.type == 2 && n->notes) {
        const float a0 = c.startBeat, len = c.lenBeats; int cnt = n->notes->count.load(), out = 0;
        std::vector<NoteEv> reg; for (int i = 0; i < cnt; i++) { NoteEv e = n->notes->n[i]; if (e.start < a0 - 1e-4f || e.start >= a0 + len - 1e-4f) continue; e.start -= a0; e.len = std::min(e.len, len - e.start); reg.push_back(e); }
        for (const NoteEv& e : reg) if (out < MAX_NOTES) n->notes->n[out++] = e;
        for (NoteEv e : reg) if (out < MAX_NOTES) { e.start += len; n->notes->n[out++] = e; }
        n->notes->count.store(out); n->startBeat = 0.f;
    } else { delete n; return false; }
    n->lenBeats = c.lenBeats * 2.f; cmd(OP_CLIP_PUT, t, s, 0, 0, 0, n); return true;
}

bool Engine::detectTransients(int t, int s, float sens) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    SampleData* sd = clips[t][s].sample; if (clips[t][s].type != 1 || !sd || sd->frames < 1024) return false;
    TrSet* ts = new TrSet(); findTransients(sd, 60.0 * SR / std::max(20.f, clips[t][s].srcBpm), sens, *ts);
    cmd(OP_CLIP_TR, t, s, 0, 0, 0, ts); return true;
}
int Engine::getTransients(int t, int s, float* out, int cap) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES || clips[t][s].type != 1) return 0;
    int n = std::min((int)clips[t][s].nTr, cap); for (int i = 0; i < n; i++) out[i] = clips[t][s].tr[i]; return n;
}

bool Engine::setClipNotes(int t, int s, const float* d, int count, float lenBeats) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    ClipCfg* cfg = new ClipCfg();
    if (clips[t][s].type == 2) { *cfg = clips[t][s]; cfg->sample = nullptr; cfg->notes = nullptr; }
    cfg->type = 2; cfg->lenBeats = std::max(0.25f, lenBeats);
    NoteList* nl = new NoteList(); count = std::min(count, MAX_NOTES);
    for (int i = 0; i < count; i++) nl->n[i] = NoteEv{d[i * 4], d[i * 4 + 1], (uint8_t)d[i * 4 + 2], (uint8_t)d[i * 4 + 3]};
    std::sort(nl->n, nl->n + count, [](const NoteEv& a, const NoteEv& b) { return a.start < b.start; });
    nl->count.store(count); cfg->notes = nl;
    cmd(OP_CLIP_PUT, t, s, 0, 0, 0, cfg);
    return true;
}

int Engine::getNotes(int t, int s, float* out, int cap) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES || clips[t][s].type != 2 || !clips[t][s].notes) return 0;
    NoteList* nl = clips[t][s].notes; int n = std::min(nl->count.load(), cap / 4);
    for (int i = 0; i < n; i++) { out[i * 4] = nl->n[i].start; out[i * 4 + 1] = nl->n[i].len; out[i * 4 + 2] = nl->n[i].pitch; out[i * 4 + 3] = nl->n[i].vel; }
    return n;
}

bool Engine::getClipInfo(int t, int s, float* o) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES) return false;
    const ClipCfg& c = clips[t][s];
    o[0] = c.type; o[1] = c.lenBeats; o[2] = c.srcBpm; o[3] = c.sample ? (float)c.sample->frames : 0.f; o[4] = c.startBeat;
    o[5] = c.notes ? (float)c.notes->count.load() : 0.f; o[6] = c.gainDb; o[7] = c.transpose;
    o[8] = c.warpMode; o[9] = c.launchMode; o[10] = c.legato; o[11] = c.launchQ; o[12] = c.actA; o[13] = c.actB; o[14] = c.chance; o[15] = c.repeats;
    o[16] = c.releaseAct; o[17] = c.loop ? 1.f : 0.f; o[18] = c.reverse ? 1.f : 0.f; o[19] = c.detune;
    o[20] = c.envShape; o[21] = c.envDepth; o[22] = c.loopStart; o[23] = c.fadeMs; o[24] = c.fadeInMs; o[25] = c.loopEnd;
    return true;
}


bool Engine::getTrackCfg(int t, float* o) {
    for (int i = 0; i < 208; i++) o[i] = 0.f;
    if (t < 0 || t >= MAX_TRACKS) return false;
    const Track& T = trk[t];
    o[0] = T.exists ? 1.f : 0.f; o[1] = T.type; o[2] = (float)T.parent; o[3] = T.vol; o[4] = T.pan; o[5] = T.sendA; o[6] = T.sendB;
    o[7] = T.active ? 1.f : 0.f; o[8] = T.solo ? 1.f : 0.f; o[9] = T.xf; o[10] = T.arm ? 1.f : 0.f; o[11] = T.monitor;
    o[12] = T.stripType; o[13] = T.stripCut; o[14] = T.stripRes; o[15] = T.stripDrive;
    o[172] = T.frozen ? 1.f : 0.f;
    o[16] = T.inst ? (float)T.inst->type : -1.f;
    for (int s = 0; s < FX_SLOTS; s++) { o[17 + s] = T.fx[s] ? (float)T.fx[s]->type : -1.f; o[21 + s] = T.fxOn[s] ? 1.f : 0.f; }
    if (T.inst) for (int i = 0; i < 16; i++) o[25 + i] = T.inst->p[i];
    for (int s = 0; s < FX_SLOTS; s++) if (T.fx[s]) for (int i = 0; i < 8; i++) { o[41 + s * 8 + i] = T.fx[s]->p[i]; o[176 + s * 8 + i] = T.fx[s]->x[i]; }
    for (int s = 0; s < MOD_SLOTS; s++) {
        const ModSlot& m = T.mod[s]; float* q = o + 80 + s * 13;
        q[0] = m.type; q[1] = m.rate; q[2] = m.shape; q[3] = m.sync; q[4] = m.value; for (int i = 0; i < 8; i++) q[5 + i] = m.steps[i];
    }
    for (int r = 0; r < MOD_ROUTES; r++) { const Route& ro = T.route[r]; float* q = o + 132 + r * 5; q[0] = ro.src; q[1] = ro.tgt; q[2] = ro.slot; q[3] = ro.param; q[4] = ro.amount; }
    return true;
}

void Engine::getProjectCfg(float* o) {
    for (int i = 0; i < 64; i++) o[i] = 0.f;
    o[0] = (float)bpm; o[1] = (float)globalQ; o[2] = retVol[0]; o[3] = retVol[1];
    for (int i = 0; i < 3; i++) { o[4 + i] = retP[0][i]; o[7 + i] = retP[1][i]; }
    o[10] = masterVol; o[11] = xfPos; o[12] = metroVol; o[13] = linToDb(limCeil); o[14] = limOn ? 1.f : 0.f; o[15] = emptyStop ? 1.f : 0.f; o[16] = recQuant ? 1.f : 0.f;
    o[17] = (float)sceneCount; o[18] = metroOn ? 1.f : 0.f; o[19] = clipOn ? 1.f : 0.f; o[52] = clipDriveDb;
    for (int i = 0; i < 32 && i < MAX_SCENES; i++) o[20 + i] = sceneBpm[i];
}

bool Engine::duplicateClip(int t, int s, int t2, int s2) {
    if (t < 0 || t >= MAX_TRACKS || s < 0 || s >= MAX_SCENES || t2 < 0 || t2 >= MAX_TRACKS || s2 < 0 || s2 >= MAX_SCENES || clips[t][s].type == 0) return false;
    cmd(OP_CLIP_PUT, t2, s2, 0, 0, 0, newCfgFrom(t, s));
    return true;
}

void Engine::captureScene(int dst) {
    if (dst < 0 || dst >= MAX_SCENES) return;
    for (int t = 0; t < MAX_TRACKS; t++) if (trk[t].exists && trk[t].type != TT_GROUP && rt[t].playing >= 0) duplicateClip(t, rt[t].playing, t, dst);
    cmd(OP_SCENE_BPM, dst, 0, 0, (float)bpm, 0);
    if (dst >= sceneCount) sceneCount = dst + 1;
}

bool Engine::setInstrument(int t, int type) { cmd(OP_INST_PUT, t, 0, 0, 0, 0, type >= 0 ? makeInstrument(type) : nullptr); return true; }
bool Engine::setEffect(int t, int slot, int type) { cmd(OP_FX_PUT, t, slot, 0, 0, 0, type >= 0 ? makeEffect(type) : nullptr); return true; }

bool Engine::setInstrumentSample(int t, const float* in, int frames, int ch, int rate, int root) {
    SampleData* sd = makeSample(in, frames, ch, rate);
    if (!sd) return false;
    cmd(OP_INST_SAMPLE, t, root, 0, 0, 0, sd); return true;
}

int Engine::setInstrumentTable(int t, int slot, const float* mono, int len, int frameSize, int mode, const char* name) {
    if (t < 0 || t >= MAX_TRACKS || slot < WT_BUILTIN || slot >= WT_SLOTS) return 0;
    WTable* w = wtFromAudio(mono, len, frameSize, mode, name); if (!w) return 0;
    int frames = w->frames; w->refs.fetch_add(1);
    { std::lock_guard<std::mutex> g(uiTabMtx); wtRelease(uiTab[t][slot]); uiTab[t][slot] = w; }
    cmd(OP_INST_TABLE, t, slot, 0, 0, 0, w); return frames;
}
void Engine::getFxMeters(int t, float* out8) {
    const bool ok = t >= 0 && t < MAX_TRACKS;
    for (int i = 0; i < FX_SLOTS; i++) out8[i] = ok ? fxMeter[t][i].load(std::memory_order_relaxed) : 0.f;
    for (int i = 0; i < MOD_SLOTS; i++) out8[4 + i] = ok ? trk[t].mod[i].out : 0.f;   // текущие выходы модуляторов (для анимации в стойке)
}
int Engine::editTableFrame(int t, int slot, int frame, const float* wave) {
    if (t < 0 || t >= MAX_TRACKS || slot < WT_BUILTIN || slot >= WT_SLOTS || !wave) return 0;
    WTable* w = nullptr;
    { std::lock_guard<std::mutex> g(uiTabMtx); if (!uiTab[t][slot] || frame < 0 || frame >= uiTab[t][slot]->frames) return 0; w = wtClone(uiTab[t][slot]); }
    wtSetFrameFromWave(w, frame, wave);
    int frames = w->frames; w->refs.fetch_add(1);
    { std::lock_guard<std::mutex> g(uiTabMtx); wtRelease(uiTab[t][slot]); uiTab[t][slot] = w; }
    cmd(OP_INST_TABLE, t, slot, 0, 0, 0, w); return frames;
}
static WTable* builtinCache(int i) {
    static std::mutex m; static WTable* c[WT_BUILTIN] = {};
    std::lock_guard<std::mutex> g(m); if (!c[i]) c[i] = wtBuiltin(i); return c[i];
}
bool Engine::getInstExt(int t, float* out) {
    if (t < 0 || t >= MAX_TRACKS || !trk[t].exists || !trk[t].inst || (trk[t].inst->type != 7 && trk[t].inst->type != 8)) return false;
    for (int i = 0; i < WTX_N; i++) out[i] = trk[t].inst->getExt(i); return true;
}
bool Engine::getFxExt(int t, int slot, float* out, int n) {
    if (t < 0 || t >= MAX_TRACKS || !trk[t].exists || slot < 0 || slot >= FX_SLOTS || !trk[t].fx[slot]) return false;
    for (int i = 0; i < n; i++) out[i] = trk[t].fx[slot]->getExt(i); return true;
}
int Engine::tableFrames(int t, int slot) {
    if (slot >= 0 && slot < WT_BUILTIN) return builtinCache(slot)->frames;
    if (t < 0 || t >= MAX_TRACKS || slot < 0 || slot >= WT_SLOTS) return 0;
    std::lock_guard<std::mutex> g(uiTabMtx); return uiTab[t][slot] ? uiTab[t][slot]->frames : 0;
}
bool Engine::tableFrame(int t, int slot, float pos, float* out) {
    const WTable* w = nullptr; WTable* held = nullptr;
    if (slot >= 0 && slot < WT_BUILTIN) w = builtinCache(slot);
    else if (t >= 0 && t < MAX_TRACKS && slot >= 0 && slot < WT_SLOTS) { std::lock_guard<std::mutex> g(uiTabMtx); held = uiTab[t][slot]; if (held) held->refs.fetch_add(1); w = held; }
    if (!w) return false;
    for (int i = 0; i < WT_N; i++) out[i] = w->read(0, clampf(pos, 0.f, 1.f), (float)i / (float)WT_N);
    if (held) wtRelease(held); return true;
}
bool Engine::tableSpectrum(int t, int slot, float pos, float* out128) {
    std::vector<float> fr(WT_N), im(WT_N, 0.f); if (!tableFrame(t, slot, pos, fr.data())) return false;
    wtFft(fr.data(), im.data(), WT_N, false);
    float mx = 1e-9f; for (int h = 1; h <= 128; h++) { out128[h - 1] = std::sqrt(fr[h] * fr[h] + im[h] * im[h]); mx = std::max(mx, out128[h - 1]); }
    for (int h = 0; h < 128; h++) out128[h] /= mx; return true;
}

void Engine::armBuffer(int t) { cmd(OP_REC_BUF, t, 0, 0, 0, 0, new SampleData(SR * REC_SECONDS, true)); }

}  // namespace mdaw
