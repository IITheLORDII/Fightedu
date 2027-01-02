#!/usr/bin/env python3
"""Koç cümlelerini Türkçe yapay zekâ sesiyle kaydeder (uygulama bunları çevrimdışı çalar).

Önce make_voice.py çalışmış olmalı (assets/voice/manifest.json). İki motor:
  piper      (ücretsiz): açık kaynak Piper'ın Türkçe sesi (tr_TR-dfki-medium; ses lisansı ticari olmayan).
             Model dosyaları tools/voice/build/piper; .github/workflows/voice.yml indirir ve çalıştırır.
  chatterbox (ücretsiz, MIT, ticari serbest): Resemble AI Chatterbox Multilingual, Türkçe; hazır ses ya da
             --voice <referans.wav>. Her klip faster-whisper ile yazıya dökülüp denetlenir.
             .github/workflows/voice-chatterbox.yml paralel parçalarla çalıştırır.
  google (isteğe bağlı): Google Cloud TTS; anahtar yalnızca GOOGLE_TTS_API_KEY ortam değişkeninden okunur.

  python3 tools/voice/synthesize.py --samples      # aday seslerle örnek cümleler (tools/voice/samples)
  python3 tools/voice/synthesize.py --voice tr_TR-fahrettin-medium
  python3 tools/voice/make_voice.py                # ölçülen sürelerle zamanlamayı yeniden kur
  python3 tools/voice/synthesize.py --engine chatterbox --audit --out yeni/   # kayıtlıları dinle, bozukları yenile
  python3 tools/voice/synthesize.py --report yeni/  # qa_*.json -> tools/voice/qa_report.md

Her klip: ham ses -> ffmpeg ile baş/son sessizlik kırpma, -16 LUFS ses seviyesi, sonda 0.15 sn boşluk,
mono Opus 24 kbps -> app/src/main/assets/voice/clips/<id>.ogg. Ham sesler tools/voice/build/raw'da önbelleklenir.
"""
import argparse
import base64
import hashlib
import concurrent.futures as cf
import json
import os
import random
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
VOICE_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "voice")
CLIPS = os.path.join(VOICE_DIR, "clips")
RAW = os.path.join(HERE, "build", "raw")
SAMPLES = os.path.join(HERE, "samples")
PIPER_DIR = os.path.join(HERE, "build", "piper")
PIPER_VOICES = sorted(f[:-5] for f in os.listdir(PIPER_DIR) if f.endswith(".onnx")) if os.path.isdir(PIPER_DIR) else []
ENDPOINT = "https://texttospeech.googleapis.com/v1/text:synthesize"

# enerjik erkek koç sesi; ilki reddedilirse sıradakiler denenir
VOICES = ["tr-TR-Chirp3-HD-Fenrir", "tr-TR-Chirp3-HD-Puck", "tr-TR-Chirp3-HD-Orus", "tr-TR-Chirp3-HD-Alnilam",
          "tr-TR-Wavenet-E", "tr-TR-Wavenet-B"]
SAMPLE_LINES = [
    "Bugünün konusu: kafa kaçırma ve eğilme. Kafa kaçırırken baş gard çizgisinden az kayar; eğilirken dizlerden in, belden değil.",
    "Üçüncü raunt, başla! Sol kroşe: kolun bir kanca gibi sabit kalır; dönüşü gövde yapar.",
    "Sol direk! Sağ direk! Sol kroşe! Son on saniye, her şeyini ver!",
    "Dinlen, kırk beş saniye. Burnundan nefes al, ağzından ver. Hazırlan!",
]


def key():
    k = os.environ.get("GOOGLE_TTS_API_KEY", "").strip()
    if not k:
        sys.exit("GOOGLE_TTS_API_KEY ortam değişkeni yok. Ortam ayarlarına ekleyip yeni oturumda çalıştır.")
    return k


def synth(text, voice, rate=1.05):
    """OGG_OPUS bayt; hata mesajlarında anahtar görünmez."""
    body = {"input": {"text": text}, "voice": {"languageCode": "tr-TR", "name": voice},
            "audioConfig": {"audioEncoding": "OGG_OPUS", "sampleRateHertz": 24000}}
    if rate:
        body["audioConfig"]["speakingRate"] = rate
    req = urllib.request.Request(ENDPOINT, data=json.dumps(body).encode("utf-8"),
                                 headers={"Content-Type": "application/json; charset=utf-8", "X-Goog-Api-Key": key()})
    for attempt in range(5):
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return base64.b64decode(json.load(resp)["audioContent"])
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", "replace")[:300]
            if e.code in (429, 500, 503) and attempt < 4:
                time.sleep(2 ** attempt)
                continue
            if e.code == 400 and rate and "speaking" in detail.lower():
                return synth(text, voice, rate=None)  # bu ses hız ayarını desteklemiyor
            raise RuntimeError(f"Google TTS {e.code}: {detail}") from None
        except urllib.error.URLError as e:
            if attempt < 4:
                time.sleep(2 ** attempt)
                continue
            raise RuntimeError(f"Ağ hatası: {e.reason}") from None


def pick_voice():
    for v in [os.environ.get("FIGHTEDU_TTS_VOICE")] + VOICES:
        if not v:
            continue
        try:
            synth("Hazır mısın?", v)
            return v
        except RuntimeError as e:
            print(f"{v}: kullanılamıyor ({e})", file=sys.stderr)
    sys.exit("Hiçbir Türkçe ses kullanılamadı.")


# Konuşma kapısı: Chatterbox bazen kelime aralarında ve cümle sonunda formantsız, alçak frekanslı bir uğultu/hırıltı
# üretir (1 kHz üstü boş). Kapı 1-10 kHz bandına (formantlar ve s/ş/f gibi sürtünmeliler) bakar: bu bantta enerji
# yokken sesi ~30 dB kısar; sonra sondaki çöp kırpılır (trim_encode). Eşik -16 LUFS'e eşitlenmiş klipler için
# ayarlandı: 1.301 klipte 300 ms'den uzun uğultu 2,4 dk -> 0,14 dk; konuşma karelerindeki fark yalnız yeniden kodlama
# kadar. Cümle içindeki 0,6 sn'den uzun duraklamalar 0,35 sn'ye kısaltılır. Sürüm değişirse --regate kayıtlı
# klipleri yeniden işler.
GATE_VERSION = "gate2"
GATE = ("asplit=2[m][k0];[k0]highpass=f=1000:p=2,lowpass=f=10000:p=2[k];"
        "[m][k]sidechaingate=threshold=0.0063:ratio=6:range=0.03:attack=5:release=200:knee=2.8:detection=rms")
# 24 kbps: konuşma için yeterli, 32 kbps'e göre ~%25 daha küçük (APK boyutu)
OPUS = ["-ac", "1", "-ar", "24000", "-c:a", "libopus", "-b:a", "24k", "-application", "voip"]


def trim_encode(wav, out_path, sr=24000, max_pause=0.6, pause=0.35):
    """Konuşma karelerini 1-8 kHz bandından bulur (en az 30 ms süren; tek karelik tıkırtı sayılmaz). Cümle içindeki
    [max_pause] sn'den uzun sessizlikleri [pause] sn'ye kısaltır (model bazen kelimeler arasında 2 sn duruyor),
    sondaki çöpü 0.12 sn pay bırakıp yumuşakça keser, sona 0.15 sn sessizlik ekler ve Opus'a kodlar."""
    import numpy as np
    x = np.frombuffer(subprocess.run(["ffmpeg", "-v", "error", "-i", wav, "-f", "f32le", "-ac", "1", "-ar", str(sr), "-"],
                                     capture_output=True, check=True).stdout, np.float32)
    if len(x) < sr // 10:
        raise RuntimeError(f"{wav}: ses boş ya da çok kısa ({len(x)} örnek)")
    f = sr // 100
    n = len(x) // f
    w = np.hanning(f)
    S = np.abs(np.fft.rfft(x[: n * f].reshape(n, f) * w, axis=1)) ** 2 * 2 / (f * (w ** 2).sum())
    fq = np.fft.rfftfreq(f, 1 / sr)
    key = 10 * np.log10(S[:, (fq >= 1000) & (fq < 8000)].sum(1) + 1e-12) > -50
    run = np.convolve(key, np.ones(3), mode="same") >= 3  # 3 ardışık kare
    sp = np.where(run)[0]
    y = x.copy()
    if len(sp):
        y = y[: min(len(y), (sp[-1] + 2) * f + int(0.12 * sr))]
        k = min(len(y), int(0.04 * sr))
        y[-k:] *= np.linspace(1, 0, k, dtype=np.float32)
        # uzun iç duraklamalar: iki konuşma karesi arası > max_pause ise ortasından kes, 10 ms çapraz geçiş
        cuts, keep, xf = [], int(pause * sr), int(0.01 * sr)
        for a, b in zip(sp[:-1], sp[1:]):
            if (b - a) * f > max_pause * sr:
                s0 = (a + 1) * f + keep // 2
                s1 = b * f - keep // 2
                if s1 - s0 > 2 * xf:
                    cuts.append((s0, s1))
        for s0, s1 in reversed(cuts):
            fade = np.linspace(1, 0, xf, dtype=np.float32)
            mix = y[s0 - xf:s0] * fade + y[s1 - xf:s1] * fade[::-1]
            y = np.concatenate([y[: s0 - xf], mix, y[s1:]])
    y = np.concatenate([y, np.zeros(int(0.15 * sr), np.float32)])
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ac", "1", "-ar", str(sr), "-i", "-", *OPUS,
                    out_path], input=y.tobytes(), check=True)


def post(raw_path, out_path):
    """Sessizlik kırp, ses seviyesini eşitle, konuşma kapısı, sondaki çöpü kırp, mono Opus 32 kbps."""
    pre = ("silenceremove=start_periods=1:start_threshold=-45dB:start_silence=0.03,"
           "areverse,silenceremove=start_periods=1:start_threshold=-45dB:start_silence=0.05,areverse,"
           "loudnorm=I=-16:TP=-1.5:LRA=11")
    # iki ayrı adım: loudnorm ile kapı aynı grafikte zincirlenince ffmpeg (6.1) çıktıyı erken kesebiliyor
    norm, gated = out_path + ".norm.wav", out_path + ".gate.wav"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", raw_path, "-af", pre, "-ac", "1", "-ar", "24000",
                    "-c:a", "pcm_s16le", norm], check=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", norm, "-filter_complex", f"[0:a]{GATE}[o]", "-map", "[o]",
                    "-ar", "24000", gated], check=True)
    trim_encode(gated, out_path)
    os.remove(norm)
    os.remove(gated)


def regate(manifest, mpath):
    """Kayıtlı (eski son işlemli) kliplere yalnız konuşma kapısını uygular; sonra süreler yeniden ölçülür."""
    if manifest.get("post") == GATE_VERSION:
        print("klipler zaten", GATE_VERSION, "ile işlenmiş")
        return

    def one(cid):
        p = os.path.join(CLIPS, f"{cid}.ogg")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", p, "-filter_complex", f"[0:a]{GATE}[o]", "-map", "[o]",
                        "-ar", "24000", p + ".gate.wav"], check=True)
        trim_encode(p + ".gate.wav", p + ".tmp.ogg")
        os.remove(p + ".gate.wav")
        os.replace(p + ".tmp.ogg", p)

    ids = [c for c in manifest["clips"] if os.path.exists(os.path.join(CLIPS, f"{c}.ogg"))]
    with cf.ThreadPoolExecutor(os.cpu_count() or 4) as ex:
        list(ex.map(one, ids))
    manifest["post"] = GATE_VERSION
    print(f"konuşma kapısı uygulandı: {len(ids)} klip", flush=True)


def duration_ms(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path],
                         capture_output=True, text=True, check=True).stdout.strip()
    return int(round(float(out) * 1000))


class GoogleEngine:
    ext = ".ogg"

    def __init__(self, voice=None):
        self.voice = voice or pick_voice()
        self.name = self.voice

    def write(self, text, path):
        with open(path, "wb") as fh:
            fh.write(synth(text, self.voice))


class PiperEngine:
    """Açık kaynak Piper; enerjik ama net bir koç temposu (length_scale < 1 hızlı)."""
    ext = ".wav"

    def __init__(self, voice):
        from piper import PiperVoice, SynthesisConfig
        model = os.path.join(PIPER_DIR, f"{voice}.onnx")
        if not os.path.exists(model):
            sys.exit(f"Piper modeli yok: {model} (voice.yml indirir)")
        self.voice = PiperVoice.load(model)
        self.cfg = SynthesisConfig(length_scale=0.92, noise_scale=0.6, noise_w_scale=0.8)
        self.name = f"piper:{voice}"

    def write(self, text, path):
        with wave.open(path, "wb") as wf:
            self.voice.synthesize_wav(text, wf, syn_config=self.cfg)


class ChatterboxEngine:
    """Resemble AI Chatterbox Multilingual (MIT): hazır ses ya da bir referans kayıttan ses; enerjik koç tonu.
    Kısa cümlelerde nadiren bozulabildiği için her klip ASR ile denetlenir ve gerekirse farklı tohumla yeniden üretilir."""
    ext = ".wav"
    asr = True

    def __init__(self, voice):
        import torch
        from chatterbox.mtl_tts import ChatterboxMultilingualTTS
        torch.set_num_threads(os.cpu_count() or 4)
        self.torch = torch
        self.voice = voice or "builtin"
        self.name = voice_name("chatterbox", self.voice)
        self.model = ChatterboxMultilingualTTS.from_pretrained(device="cpu")
        if self.voice != "builtin":
            if not os.path.exists(self.voice):
                sys.exit(f"Referans ses yok: {self.voice}")
            self.model.prepare_conditionals(self.voice, exaggeration=0.6)

    def write(self, text, path, attempt=0):
        import torchaudio
        seed = int(hashlib.sha1(f"{text}|{attempt}".encode()).hexdigest()[:8], 16)
        self.torch.manual_seed(seed)
        random.seed(seed)
        if len(text) <= 20 and attempt % 2:
            # kısa komutlarda enerjik ayar bazen kelimeyi bozar: tek numaralı denemeler daha kararlı
            wav = self.model.generate(text, language_id="tr", exaggeration=0.5, cfg_weight=0.5, temperature=0.6)
        else:
            wav = self.model.generate(text, language_id="tr", exaggeration=0.6, cfg_weight=0.4, temperature=0.8)
        torchaudio.save(path, wav, self.model.sr)


def voice_name(kind, voice):
    if kind == "chatterbox":
        if not voice or voice == "builtin":
            return "chatterbox:builtin"
        with open(voice, "rb") as fh:
            return "chatterbox:ref-" + hashlib.sha1(fh.read()).hexdigest()[:8]
    return f"{kind}:{voice}"


def make_engine(kind, voice):
    if kind == "google":
        key()
        return GoogleEngine(voice)
    if kind == "chatterbox":
        return ChatterboxEngine(voice)
    return PiperEngine(voice or PIPER_VOICES[0])


# --------------------------------------------------------------------------------------------
# Otomatik dinleme kontrolü: klip yazıya dökülür, okunması istenen metinle karşılaştırılır
# --------------------------------------------------------------------------------------------
_TR = str.maketrans({"İ": "i", "I": "ı"})
LIMIT = 0.3        # kayıt sırasında: bunu aşan deneme yeniden üretilir
AUDIT_LIMIT = 0.2  # denetimde: bunu aşan (ya da tekrarlı/süresi aykırı) klip yeniden kaydedilir


# ASR ödünç kelimeleri İngilizce yazar; okunuşu aynı olduğu için hata sayılmaz
LOANS = {"round": "raunt", "rounds": "raunt", "block": "blok", "squat": "skuat", "squad": "skuat",
         "kickbox": "kik boks", "kickboks": "kik boks", "crochet": "kroşe"}


def _spell(m, ordinal=False):
    n = int(m.group(1))
    if n >= 1000:
        return m.group()
    sys.path.insert(0, HERE)
    from make_voice import num, ordinal as ord_
    return f" {ord_(n) if ordinal else num(n)} "


def norm(s, ordinal=False):
    """Küçük harf, noktalama yok; ASR'nin yazdığı rakamlar Türkçe okunuşa çevrilir ("16" -> "on altı";
    ordinal=True iken "4." -> "dördüncü")."""
    s = s.translate(_TR).lower()
    if ordinal:
        s = re.sub(r"(\d+)\.", lambda m: _spell(m, True), s)
    s = re.sub(r"(\d+)", _spell, s)
    s = "".join(ch if ch.isalnum() or ch.isspace() else " " for ch in s)
    return " ".join(LOANS.get(w, w) for w in s.split())


def repeated(ref, hyp):
    """Seste metinde olmayan bir tekrar var mı ("Dinç gel. Dinç gel.")? Model bazen cümle sonunu yineler."""
    r, h = norm(ref).split(), norm(hyp).split()

    def same(x, y):  # Türkçe ekler: "direk" ~ "direğin" (ilk 4 harf)
        return x == y or (len(x) >= 4 and len(y) >= 4 and x[:4] == y[:4])

    def in_ref(seq):
        return any(all(same(x, y) for x, y in zip(seq, r[j:j + len(seq)])) for j in range(len(r) - len(seq) + 1))

    for n in range(1, 5):
        for i in range(len(h) - 2 * n + 1):
            a = h[i:i + n]
            if a == h[i + n:i + 2 * n] and len("".join(a)) >= 3 and not in_ref(a + a):
                return True
    return False


def judge_score(text, heard, seconds):
    """Dönüş: (puan, neden). Puan boşluksuz karakter hata oranı; tekrar ya da aykırı süre +1."""
    score, why = cer(text, heard), []
    if repeated(text, heard):
        score += 1.0
        why.append("tekrar")
    est = max(0.6, len(text) / 14.0)
    if not (0.35 * est <= seconds <= 2.5 * est + 1.0):
        score += 1.0  # aşırı kısa/uzun: büyük olasılıkla bozuk
        why.append("süre")
    return score, ",".join(why)


def cer(ref, hyp):
    # "4." hem "dört" hem "dördüncü" okunabilir: ikisinden iyisi alınır
    return min(_cer(ref, hyp, False), _cer(ref, hyp, True))


def _cer(ref, hyp, ordinal):
    # boşluklar sayılmaz: ASR'nin kelime bölmesi ("sıra da ki") hata değildir
    a, b = norm(ref).replace(" ", ""), norm(hyp, ordinal).replace(" ", "")
    if not a:
        return 0.0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i] + [0] * len(b)
        for j, cb in enumerate(b, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb))
        prev = cur
    return prev[-1] / len(a)


# tek kelimelik komutlar bağlamsız kalmasın diye alan sözlüğü (bozuk sesi yine yakalar)
PROMPT = ("Antrenman komutları: sol direk, sağ direk, sol kroşe, sağ aparkat, raunt, garda dön, eğil, blok, köprü, "
          "skuat, şınav, plank, tekme, dinlen.")


class Judge:
    def __init__(self):
        from faster_whisper import WhisperModel
        self.model = WhisperModel("small", device="cpu", compute_type="int8")

    def hear(self, path, prompt=True):
        segs, _ = self.model.transcribe(path, language="tr", beam_size=1, vad_filter=False,
                                        condition_on_previous_text=False, initial_prompt=PROMPT if prompt else None)
        return " ".join(s.text for s in segs).strip()

    def words(self, path):
        """Kelime zaman damgaları: [(kelime, başlangıç sn, bitiş sn)]."""
        segs, _ = self.model.transcribe(path, language="tr", beam_size=1, vad_filter=False,
                                        condition_on_previous_text=False, initial_prompt=PROMPT, word_timestamps=True)
        return [(w.word, float(w.start), float(w.end)) for seg in segs for w in (seg.words or [])]

    def strict(self, text, path):
        """Sözlüklü ve sözlüksüz dinlemenin ortalaması: sözlük kötü bir kaydı "doğru duyup" gizleyemesin."""
        d = wav_seconds(path)
        h1, h2 = self.hear(path), self.hear(path, prompt=False)
        (s1, w1), (s2, w2) = judge_score(text, h1, d), judge_score(text, h2, d)
        return (s1 + s2) / 2, h1 if h1 == h2 else f"{h1} / {h2}", w1 or w2


def wav_seconds(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path],
                         capture_output=True, text=True, check=True).stdout.strip()
    return float(out or 0)


def _similar(a, b):
    import difflib
    return a == b or (len(a) >= 3 and len(b) >= 3 and
                      (a[:4] == b[:4] or difflib.SequenceMatcher(None, a, b).ratio() >= 0.6))


def edge_plan(text, words, dur, pad_in=0.12, pad_out=0.3, min_cover=0.6):
    """Cümlenin gerçekten konuşulduğu aralık (t0, t1); Chatterbox'ın cümle öncesi/sonrası ürettiği nefes, hırıltı ve
    uğultu bunun dışında kalır. Duyulan kelimeler beklenen kelimelerle (yazım farkına toleranslı) hizalanır; çöpten
    uydurulan kelimeler eşleşmez. İlk/son beklenen kelime duyulmadıysa o kenara dokunulmaz. Hizalama zayıfsa None."""
    exp = norm(text).split()
    heard = [(tok, a, b) for w, a, b in words for tok in norm(w).split()]
    n, m = len(heard), len(exp)
    if not n or not m:
        return None
    L = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n - 1, -1, -1):
        for j in range(m - 1, -1, -1):
            L[i][j] = L[i + 1][j + 1] + 1 if _similar(heard[i][0], exp[j]) else max(L[i + 1][j], L[i][j + 1])
    pairs, i, j = [], 0, 0
    while i < n and j < m:
        if _similar(heard[i][0], exp[j]) and L[i][j] == L[i + 1][j + 1] + 1:
            pairs.append((i, j))
            i, j = i + 1, j + 1
        elif L[i + 1][j] >= L[i][j + 1]:
            i += 1
        else:
            j += 1
    if len(pairs) < (m / 2 if m <= 3 else min_cover * m):  # kısa komutlarda yarısı yeter ("Saat direk")
        return None
    (h0, e0), (h1, e1) = pairs[0], pairs[-1]
    # baş: ilk beklenen kelime eşleştiyse onun başı; değilse ve önünde duyulan kelime varsa (yanlış duyulmuş ilk
    # kelimeler) duyulan ilk kelimenin başı; hiçbiri yoksa dokunma
    t0 = heard[h0][1] if e0 == 0 else heard[0][1] if h0 > 0 else None
    # son: son beklenen kelime eşleştiyse onun sonu; değilse eksik kelime sayısı kadar sonraki duyulan kelimenin sonu
    k = m - 1 - e1
    t1 = heard[h1 + k][2] if h1 + k < n else None
    t0 = 0.0 if t0 is None else max(0.0, t0 - pad_in)
    t1 = dur if t1 is None else min(dur, t1 + pad_out)
    return (t0, t1) if t1 - t0 > 0.3 else None


def cut_to(src, dst_wav, t0, t1, sr=24000):
    """[t0, t1] aralığını yumuşak giriş/çıkışla float WAV olarak yazar."""
    import numpy as np
    x = np.frombuffer(subprocess.run(["ffmpeg", "-v", "error", "-i", src, "-f", "f32le", "-ac", "1", "-ar", str(sr), "-"],
                                     capture_output=True, check=True).stdout, np.float32)
    y = x[int(t0 * sr): int(t1 * sr)].copy()
    a, b = min(len(y), int(0.015 * sr)), min(len(y), int(0.04 * sr))
    if t0 > 0:
        y[:a] *= np.linspace(0, 1, a, dtype=np.float32)
    y[-b:] *= np.linspace(1, 0, b, dtype=np.float32)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ac", "1", "-ar", str(sr), "-i", "-",
                    "-c:a", "pcm_f32le", dst_wav], input=y.tobytes(), check=True)


def edge_cut(judge, text, src, base, tmpdir):
    """Kelime damgalarına göre kırpılmış hâli dener; kırpılmış sesi yeniden dinler ve okunan metin kötüleşmediyse
    (puan <= base + 0.03) kabul eder. Whisper uzun duraklama ya da mırıltı olan yerlerde kelime zamanlarını erkene
    koyabiliyor; bu kontrol gerçek kelimelerin kesilmesini önler. Önce iki kenar, olmazsa yalnız baş denenir.
    Dönüş: (wav yolu, kesilen sn) ya da (None, 0)."""
    dur = wav_seconds(src)
    plan = edge_plan(text, judge.words(src), dur)
    if not plan:
        return None, 0.0
    tries = [plan] + ([(plan[0], dur)] if plan[0] > 0.12 and dur - plan[1] > 0.05 else [])
    for t0, t1 in tries:
        cut = t0 + dur - t1
        if cut <= 0.12:
            continue
        wav = os.path.join(tmpdir, "edge.wav")
        cut_to(src, wav, t0, t1)
        score, _ = judge_score(text, judge.hear(wav), wav_seconds(wav))
        if score <= base + 0.03:
            return wav, cut
    return None, 0.0


def trim_edges(judge, text, path, base):
    """Ham kaydın kenarlarını yerinde kırpar (edge_cut doğrulamasıyla). Dönüş: kesilen süre (sn)."""
    wav, cut = edge_cut(judge, text, path, base, os.path.dirname(path) or ".")
    if wav:
        os.replace(wav, path)
    return cut


def record(eng, judge, text, raw, attempts=4, limit=LIMIT, first=0, strict=False):
    """Klibi üretir; ASR varsa okunanla metni karşılaştırıp en iyi denemeyi tutar. Dönüş: (puan, duyulan, neden).
    [first]: ilk denemenin numarası (tohum); yeniden kayıtta önceki denemelerden farklı ses çıksın diye.
    [strict]: Judge.strict ile puanla (zorla yeniden kayıtta)."""
    tmp = raw[: -len(eng.ext)] + ".try{}" + eng.ext
    best = None
    for k in range(first, first + (attempts if judge else 1)):
        path = tmp.format(k)
        if isinstance(eng, ChatterboxEngine):
            eng.write(text, path, attempt=k)
        else:
            eng.write(text, path)
        if not judge:
            best = (0.0, "", "", path)
            break
        if strict:
            score, heard, why = judge.strict(text, path)
        else:
            heard = judge.hear(path)
            score, why = judge_score(text, heard, wav_seconds(path))
        if best is None or score < best[0]:
            if best:
                os.remove(best[3])
            best = (score, heard, why, path)
        else:
            os.remove(path)
        if score <= limit:
            break
    os.replace(best[3], raw)
    if judge and raw.endswith(".wav"):
        trim_edges(judge, text, raw, best[0])  # cümle öncesi/sonrası çöp
    return best[0], best[1], best[2]


def samples(kind, voice=None):
    os.makedirs(SAMPLES, exist_ok=True)
    text = " ".join(SAMPLE_LINES)
    voices = PIPER_VOICES if kind == "piper" else [voice or "builtin"] if kind == "chatterbox" else VOICES
    made = []
    for v in voices:
        try:
            eng = make_engine(kind, v)
        except SystemExit as e:
            print(f"{v}: {e}", file=sys.stderr)
            continue
        label = eng.name.replace(":", "-") if kind == "chatterbox" else v
        raw = os.path.join(SAMPLES, f"{label}.raw{eng.ext}")
        if kind == "chatterbox":
            # uzun metinde kalite düşer: cümle cümle üret, araya kısa boşluk koyarak birleştir
            judge = Judge()
            parts = []
            for i, line in enumerate(SAMPLE_LINES):
                part = os.path.join(SAMPLES, f"{label}.part{i}{eng.ext}")
                score, heard, _ = record(eng, judge, say_line(line), part)
                print(f"  cümle {i + 1}: CER {score:.2f} · duyulan: {heard}", flush=True)
                parts.append(part)
            inputs = sum((["-i", p] for p in parts), [])
            n = len(parts)
            graph = "".join(f"[{i}]apad=pad_dur=0.35[a{i}];" for i in range(n)) + "".join(f"[a{i}]" for i in range(n))
            subprocess.run(["ffmpeg", "-v", "error", "-y", *inputs, "-filter_complex", graph + f"concat=n={n}:v=0:a=1",
                            raw], check=True)
            for p in parts:
                os.remove(p)
        else:
            eng.write(text, raw)
        v = label
        out = os.path.join(SAMPLES, f"{v}.m4a")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", raw, "-af", "loudnorm=I=-16", "-ac", "1", "-c:a", "aac",
                        "-b:a", "64k", out], check=True)
        os.remove(raw)
        made.append(v)
        print("örnek:", v, flush=True)
    listed = sorted(f for f in os.listdir(SAMPLES) if f.endswith(".m4a"))
    with open(os.path.join(SAMPLES, "README.md"), "w", encoding="utf-8") as fh:
        fh.write("# Koç sesi örnekleri\n\n" + text + "\n\n" + "\n".join(f"- {f}" for f in listed) + "\n\n"
                 + LICENSES)


def mean_volume(path):
    out = subprocess.run(["ffmpeg", "-v", "info", "-nostats", "-i", path, "-af", "volumedetect", "-f", "null", "-"],
                         capture_output=True, text=True).stderr
    for line in out.splitlines():
        if "mean_volume" in line:
            return float(line.split(":")[1].split()[0])
    return -99.0


LICENSES = """## Lisanslar
- `piper-tr_TR-dfki-medium`: Piper (GPL-3 motor); ses modeli DFKI veri setiyle eğitildi, CC BY-NC-SA 4.0
  (ticari olmayan kullanım).
- `chatterbox-*`: Resemble AI Chatterbox Multilingual, MIT lisansı (ticari kullanım serbest).

Uygulamadaki kayıtlar Chatterbox'ın hazır sesiyle yapıldı (`app/src/main/assets/voice/manifest.json` -> `voice`);
otomatik dinleme raporu: `tools/voice/qa_report.md`.
"""


def say_line(line):
    sys.path.insert(0, HERE)
    from make_voice import say_text
    return say_text(line)


def finalize(manifest, mpath, name):
    bad = []
    for cid, c in manifest["clips"].items():
        p = os.path.join(CLIPS, f"{cid}.ogg")
        if not os.path.exists(p):
            bad.append(f"{cid}: dosya yok")
            continue
        c["ms"], c["measured"] = duration_ms(p), True
        if c["ms"] < 300:
            bad.append(f"{cid}: çok kısa ({c['ms']} ms) '{c['text']}'")
    for cid in random.Random(1).sample(sorted(manifest["clips"]), min(40, len(manifest["clips"]))):
        p = os.path.join(CLIPS, f"{cid}.ogg")
        v = mean_volume(p) if os.path.exists(p) else -99
        if v < -45:
            bad.append(f"{cid}: sessiz ({v} dB)")
    if bad:
        sys.exit("Kalite kontrolü geçmedi:\n" + "\n".join(bad[:30]))
    manifest["voice"] = name
    with open(mpath, "w", encoding="utf-8") as fh:
        json.dump(manifest, fh, ensure_ascii=False, indent=0)
        fh.write("\n")
    total = sum(c["ms"] for c in manifest["clips"].values()) / 60000
    size = sum(os.path.getsize(os.path.join(CLIPS, f)) for f in os.listdir(CLIPS)) / 1e6
    print(f"tamam: {len(manifest['clips'])} klip, {total:.1f} dk ses, {size:.1f} MB. Şimdi: make_voice.py", flush=True)


def shard_of(ids, shard):
    if not shard:
        return ids, "all"
    i, n = (int(x) for x in shard.split("/"))
    return ids[i::n], f"{i}of{n}"


def edges(manifest, args):
    """Kayıtlı klipleri kelime damgalarıyla dinler; cümle öncesi/sonrasındaki çöp 0.12 sn'yi aşıyorsa ve kırpılmış
    hâl aynı netlikte okunuyorsa klibi kırpıp --out'a yazar. Kırpılamayan ve metnine göre çok uzun klipler (cümleye
    mırıltı karışmış) yeni tohumlarla yeniden kaydedilir. QA: <out>/qa_<parça>.json (cut / redo)."""
    ids, tag = shard_of(sorted(manifest["clips"]), args.shard)
    out_dir = args.out or CLIPS
    os.makedirs(out_dir, exist_ok=True)
    judge, qa, total, eng = Judge(), {}, 0.0, None
    tmp = tempfile.mkdtemp()
    kept = redo = 0
    for cid in ids:
        p = os.path.join(CLIPS, f"{cid}.ogg")
        text = manifest["clips"][cid]["say"]
        dur = wav_seconds(p)
        heard = judge.hear(p)
        base, why = judge_score(text, heard, dur)
        q = dict(text=text, heard=heard, cer=round(base, 3), why=why)
        wav, cut = edge_cut(judge, text, p, base, tmp)
        if wav:
            trim_encode(wav, os.path.join(out_dir, f"{cid}.ogg"))
            q["cut"] = round(cut, 2)
            total += cut
            print(f"  -{cut:.2f} sn  '{text}'", flush=True)
        elif dur > max(2.5, 1.5 * len(text) / 12):  # ~12 harf/sn: çok uzun ve kırpılamadı -> yeniden kaydet
            kept += 1
            if eng is None:
                eng = make_engine(args.engine, args.voice)
            raw = os.path.join(tmp, cid + eng.ext)
            score, nh, nw = record(eng, judge, text, raw, attempts=args.attempts, limit=AUDIT_LIMIT, first=args.first)
            new = os.path.join(tmp, cid + ".ogg")
            post(raw, new)
            nd = wav_seconds(new)
            if score <= base + 0.02 and nd < dur * 0.85:
                os.replace(new, os.path.join(out_dir, f"{cid}.ogg"))
                q.update(heard=nh, cer=round(score, 3), why=nw, redo=True, was=base, was_heard=heard, was_why=why)
                redo += 1
            print(f"  uzun {dur:.1f}s -> {'yeniden kaydedildi ' + format(nd, '.1f') + 's' if q.get('redo') else 'eskisi kaldı'}"
                  f"  '{text}'", flush=True)
            for f in (raw, new):
                if os.path.exists(f):
                    os.remove(f)
        qa[cid] = q
    print(f"kenar temizliği: {len(ids)} klip, kırpılan {sum('cut' in q for q in qa.values())} ({total:.1f} sn), "
          f"kırpılamayan uzun {kept}, yeniden kaydedilen {redo}", flush=True)
    with open(os.path.join(out_dir, f"qa_{tag}.json"), "w", encoding="utf-8") as fh:
        json.dump(qa, fh, ensure_ascii=False, indent=1)


def audit(manifest, args):
    """Kayıtlı klipleri yazıya döküp denetler; eşiği aşan, tekrarlı ya da süresi aykırı olanları yeni tohumlarla
    yeniden kaydeder ve yalnız daha iyi çıkanı --out klasörüne yazar. QA kaydı: <out>/qa_<parça>.json."""
    ids, tag = shard_of(sorted(manifest["clips"]), args.shard)
    out_dir = args.out or CLIPS
    os.makedirs(out_dir, exist_ok=True)
    judge = Judge()
    only = {t.strip() for t in (args.only or "").split("|") if t.strip()}
    qa, flagged, forced = {}, [], set()
    for k, cid in enumerate(ids, 1):
        p = os.path.join(CLIPS, f"{cid}.ogg")
        c = manifest["clips"][cid]
        text = c["say"]
        if not os.path.exists(p):  # metni yeni değişmiş: kaydı yok
            qa[cid] = dict(text=text, heard="", cer=99.0, why="yok")
            flagged.append(cid)
            continue
        if text in only or c["text"] in only:  # zorla yeniden kayıt: eskisi de sıkı ölçüyle puanlanır
            score, heard, why = judge.strict(text, p)
            forced.add(cid)
        else:
            heard = judge.hear(p)
            score, why = judge_score(text, heard, wav_seconds(p))
        qa[cid] = dict(text=text, heard=heard, cer=round(score, 3), why=why)
        if score > AUDIT_LIMIT or cid in forced:
            flagged.append(cid)
    print(f"dinlendi: {len(ids)} klip, yeniden kaydedilecek {len(flagged)} (zorla: {len(forced)})", flush=True)
    if flagged:
        eng = make_engine(args.engine, args.voice)
        if manifest.get("voice") != eng.name:
            sys.exit(f"Klipler {manifest.get('voice')} ile kaydedilmiş, denetim sesi {eng.name}: önce tam kayıt yapın.")
        tmp = tempfile.mkdtemp()
        for cid in flagged:
            old, raw = qa[cid], os.path.join(tmp, cid + eng.ext)
            if cid in forced:  # erken durmadan 12 deneme, sıkı ölçüyle en iyisi
                score, heard, why = record(eng, judge, old["text"], raw, attempts=max(12, args.attempts), limit=-1,
                                           first=args.first, strict=True)
            else:
                score, heard, why = record(eng, judge, old["text"], raw, attempts=args.attempts, limit=AUDIT_LIMIT,
                                           first=args.first)
            better = score < old["cer"]
            if better:
                post(raw, os.path.join(out_dir, f"{cid}.ogg"))
                qa[cid] = dict(text=old["text"], heard=heard, cer=round(score, 3), why=why, was=old["cer"],
                               was_heard=old["heard"], was_why=old["why"])
            os.remove(raw)
            print(f"  {old['cer']:.2f} -> {score:.2f} {'yenilendi' if better else 'eskisi kaldı'}  '{old['text']}'"
                  f"  ->  '{heard}'", flush=True)
    with open(os.path.join(out_dir, f"qa_{tag}.json"), "w", encoding="utf-8") as fh:
        json.dump(qa, fh, ensure_ascii=False, indent=1)


def report(folder):
    """Parça QA kayıtlarını birleştirir, özeti yazdırır ve tools/voice/qa_report.md'yi yazar."""
    import glob
    qa = {}
    for f in sorted(glob.glob(os.path.join(folder, "qa_*.json"))):
        with open(f, encoding="utf-8") as fh:
            qa.update(json.load(fh))
    if not qa:
        sys.exit(f"{folder}: QA kaydı yok")
    vals = [q["cer"] for q in qa.values()]
    fixed = [q for q in qa.values() if "was" in q]
    weak = sorted((q for q in qa.values() if q["cer"] > AUDIT_LIMIT), key=lambda q: -q["cer"])
    avg = sum(min(v, 1.0) for v in vals) / len(vals)
    head = (f"{len(qa)} klip, ort. hata {avg:.3f}, yeniden kaydedilen {len(fixed)}, "
            f"hâlâ eşiği ({AUDIT_LIMIT}) aşan {len(weak)} (tekrar: {sum('tekrar' in q.get('why', '') for q in weak)}, "
            f"süre: {sum('süre' in q.get('why', '') for q in weak)})")
    cuts = [q["cut"] for q in qa.values() if "cut" in q]
    if cuts:
        head += f"; kenar temizliği: {len(cuts)} klipten toplam {sum(cuts):.0f} sn çöp kırpıldı"
    print("ASR:", head, flush=True)
    lines = ["# Koç sesi otomatik dinleme raporu", "",
             "Her klip faster-whisper (small) ile yazıya döküldü ve okunması istenen metinle karşılaştırıldı. Puan: "
             "boşluksuz karakter hata oranı (ASR rakamları okunuşa çevrilir); metinde olmayan bir tekrar ya da "
             "aykırı süre +1. ASR da yanılabilir: listedekiler kulakla kontrol edilmeli.", "", head, ""]
    if weak:
        lines += ["## Eşiği aşanlar", "", "| puan | neden | metin | duyulan |", "|---|---|---|---|"]
        lines += [f"| {q['cer']:.2f} | {q.get('why') or '-'} | {q['text']} | {q['heard']} |" for q in weak]
    if fixed:
        lines += ["", "## Yeniden kaydedilenler", "", "| önce | sonra | metin | önce duyulan |", "|---|---|---|---|"]
        lines += [f"| {'yeni' if q['was'] >= 99 else format(q['was'], '.2f')} | {q['cer']:.2f} | {q['text']} | "
                  f"{q['was_heard'] or '-'} |"
                  for q in sorted(fixed, key=lambda q: -q["was"])]
    with open(os.path.join(HERE, "qa_report.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--engine", choices=["piper", "google", "chatterbox"], default="piper")
    ap.add_argument("--shard", default=None, help="i/N: yalnız i. parçayı kaydet (paralel işler için)")
    ap.add_argument("--out", default=None, help="klipleri bu klasöre yaz (parça işleri)")
    ap.add_argument("--finalize", action="store_true", help="kayıtlı kliplerin sürelerini ölç, manifesti yaz")
    ap.add_argument("--asr", action="store_true", help="her klibi yazıya döküp metinle karşılaştır (chatterbox'ta hep açık)")
    ap.add_argument("--voice", default=None)
    ap.add_argument("--samples", action="store_true")
    ap.add_argument("--jobs", type=int, default=4)
    ap.add_argument("--limit", type=int, default=0, help="en fazla bu kadar klip (deneme için)")
    ap.add_argument("--redo", action="store_true", help="var olan klipleri de yeniden kaydet (ses değişince)")
    ap.add_argument("--audit", action="store_true",
                    help="kayıtlı klipleri dinle; bozuk olanları yeniden kaydet (--out klasörüne yalnız değişenler)")
    ap.add_argument("--missing", action="store_true",
                    help="yalnız uygulamada dosyası olmayan klipleri kaydet (metin değişince; --shard ile de)")
    ap.add_argument("--edges", action="store_true",
                    help="kayıtlı kliplerin cümle öncesi/sonrası çöpünü kelime damgalarıyla kırp (--out'a yalnız değişenler)")
    ap.add_argument("--regate", action="store_true",
                    help="kayıtlı kliplere konuşma kapısını uygula (bir kez), süreleri yeniden ölç")
    ap.add_argument("--first", type=int, default=4, help="audit: ilk deneme numarası (önceki turların tohumlarını atla)")
    ap.add_argument("--attempts", type=int, default=6, help="audit: klip başına en fazla deneme")
    ap.add_argument("--only", default="", help="audit: '|' ile ayrılmış metinler; bunlar eşik altında olsa da "
                                                "zorla yeniden kaydedilir (sıkı ölçü, 12 deneme)")
    ap.add_argument("--report", default=None, metavar="KLASÖR", help="parçaların qa_*.json dosyalarından rapor yaz")
    args = ap.parse_args()
    if args.samples:
        return samples(args.engine, args.voice)
    if args.report:
        return report(args.report)
    mpath = os.path.join(VOICE_DIR, "manifest.json")
    with open(mpath, encoding="utf-8") as fh:
        manifest = json.load(fh)
    if args.audit:
        return audit(manifest, args)
    if args.edges:
        return edges(manifest, args)
    if args.regate:
        regate(manifest, mpath)
        return finalize(manifest, mpath, manifest.get("voice") or voice_name(args.engine, args.voice))
    if args.finalize:
        return finalize(manifest, mpath, voice_name(args.engine, args.voice))
    eng = make_engine(args.engine, args.voice)
    print("ses:", eng.name, flush=True)
    if manifest.get("voice") and manifest["voice"] != eng.name:
        args.redo = True  # başka bir sesle kaydedilmiş klipler karışmasın
    out_dir = args.out or CLIPS
    os.makedirs(out_dir, exist_ok=True)
    raw_dir = os.path.join(RAW, eng.name.replace(":", "_"))
    os.makedirs(raw_dir, exist_ok=True)
    ids, _ = shard_of(sorted(manifest["clips"]), args.shard)
    if args.shard and not args.missing:
        args.redo = True
    have = CLIPS if args.missing else out_dir
    todo = [cid for cid in ids if args.redo or not os.path.exists(os.path.join(have, f"{cid}.ogg"))]
    if args.limit:
        todo = todo[:args.limit]
    print(f"{len(todo)} klip kaydedilecek ({len(ids) - len(todo)} hazır)", flush=True)

    # 1) ham ses (yerel modeller tek süreçte sırayla); gerekirse ASR denetimi ve yeniden deneme
    judge = Judge() if (args.asr or getattr(eng, "asr", False)) else None
    raws, qa = {}, {}
    for k, cid in enumerate(todo, 1):
        raw = os.path.join(raw_dir, cid + eng.ext)
        text = manifest["clips"][cid]["say"]
        if not os.path.exists(raw):
            score, heard, why = record(eng, judge, text, raw)
            qa[cid] = dict(text=text, heard=heard, cer=round(score, 3), why=why)
        raws[cid] = raw
        if k % 25 == 0 or k == len(todo):
            done = [q["cer"] for q in qa.values()]
            info = f", ort. CER {sum(done) / len(done):.3f}" if judge and done else ""
            print(f"  ses {k}/{len(todo)}{info}", flush=True)
    if judge:
        os.makedirs(os.path.join(HERE, "build"), exist_ok=True)
        tag = args.shard.replace("/", "of") if args.shard else "all"
        with open(os.path.join(out_dir, f"qa_{tag}.json"), "w", encoding="utf-8") as fh:
            json.dump(qa, fh, ensure_ascii=False, indent=1)
        worst = sorted(qa.items(), key=lambda kv: -kv[1]["cer"])[:15]
        print("En zayıf klipler:", flush=True)
        for cid, q in worst:
            print(f"  {q['cer']:.2f}  '{q['text']}'  ->  '{q['heard']}'", flush=True)
        over = sum(1 for q in qa.values() if q["cer"] > LIMIT)
        print(f"Eşiği ({LIMIT}) aşan: {over}/{len(qa)}", flush=True)

    # 2) son işlem paralel
    def one(cid):
        out = os.path.join(out_dir, f"{cid}.ogg")
        post(raws[cid], out + ".tmp.ogg")
        os.replace(out + ".tmp.ogg", out)

    with cf.ThreadPoolExecutor(args.jobs) as ex:
        list(ex.map(one, todo))
    if args.shard or args.out:
        print(f"parça bitti: {len(todo)} klip -> {out_dir}", flush=True)
        return
    # 3) süreler ve kalite kontrolü
    finalize(manifest, mpath, eng.name)


if __name__ == "__main__":
    main()
