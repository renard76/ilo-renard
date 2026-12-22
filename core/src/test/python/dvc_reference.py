#!/usr/bin/env python3
"""Génère les vecteurs de référence du test différentiel du décodeur DVC.

Le décodeur de référence est celui de ILO2Remastered (MIT, https://github.com/deddy2101/ILO2Remastered,
fichier ilo2/dvc.py). Ce script importe ce module tel quel et lui passe deux familles de flux :

  * 500 flux d'octets pseudo-aléatoires reproductibles (graine fixe, longueurs 64 à 20000, générateur
    SplitMix64 identique à celui de DvcDifferentialTest.java : rien à stocker que le résumé) ;
  * 40 flux « guidés » (--smart) : le module Python sert d'oracle pour éviter les états d'erreur et
    pour insérer des séquences valides (changement de mode, répétitions de blocs, commandes
    firmware : impression, cadence, suspension, changement de clé, prise de contrôle). Ces flux ne
    sont pas reproductibles sans Python : ils sont enregistrés en hexadécimal dans la ressource.

Pour chaque flux, la sortie est "index longueur nb_événements sha256" (+ " hex" pour --smart), le
sha256 portant sur les événements, un par ligne : B x y crc32(blocs ARGB big-endian), R w h,
S champ texte-en-hex, F (rafraîchissement demandé), K (changement de clé), Z (prise de contrôle).

Usage (depuis core/src/test) :
    python3 python/dvc_reference.py /chemin/ILO2Remastered > resources/dvc/reference-vectors.txt
    python3 python/dvc_reference.py /chemin/ILO2Remastered --smart > resources/dvc/smart-streams.txt
    python3 python/dvc_reference.py /chemin/ILO2Remastered --dump 17    # événements du flux aléatoire 17
    python3 python/dvc_reference.py /chemin/ILO2Remastered --file flux.bin > resources/dvc/real-ilo2-novideo.txt
        # flux DVC déchiffré capturé sur un vrai iLO 2 (Ilo2Console.DvcTap)

Trois écarts volontaires avec le module Python (le test Java suit l'applet HP décompilé, pas ce
module) sont neutralisés ici :
  * video_detected vaut False au départ dans l'applet (True dans le module Python) ;
  * NEXT_1[31] est une variable globale modifiée par le décodeur : remise à 35 avant chaque flux ;
  * cmd_p_buff est borné à 256 entrées dans le module Python (IndexError au 257e paramètre) :
    remplacé par une liste assez grande.
"""
import copy
import hashlib
import importlib.util
import struct
import sys
import zlib

M64 = (1 << 64) - 1
STREAMS = 500
SMART_STREAMS = 40
BASE_SEED = 0x494C4F32DC000000
SMART_SEED = 0x494C4F32DD000000


class SplitMix64:
    def __init__(self, seed):
        self.state = seed & M64

    def next(self):
        self.state = (self.state + 0x9E3779B97F4A7C15) & M64
        z = self.state
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & M64
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & M64
        return z ^ (z >> 31)


def bits_to_bytes(bits):
    bits = list(bits)
    while len(bits) % 8:
        bits.append(0)
    out = bytearray()
    for i in range(0, len(bits), 8):
        byte = 0
        for k in range(8):
            byte |= bits[i + k] << k
        out.append(byte)
    return bytes(out)


def field(value, n):
    """Champ de n bits écrit bit de poids fort d'abord (le décodeur lit les champs inversés)."""
    return [(value >> b) & 1 for b in range(n - 1, -1, -1)]


def mode_header(w, h, c):
    return bytes([0, 0, 0, 0, 0, 1]) + bits_to_bytes([1, 0, 1, 1, 0, 0] + field(w, 7) + field(h, 7) + field(c, 4))


def gen_stream(index):
    rng = SplitMix64(BASE_SEED + index)
    length = 64 + rng.next() % (20000 - 64 + 1)
    kind = index % 6
    out = bytearray()
    if kind == 1:
        out += bytes(5)
    if kind in (4, 5):
        w = 1 + rng.next() % 20
        h = rng.next() % 15
        c = rng.next() % 16
        out += mode_header(w, h, c)
    next_reset = 200 + rng.next() % 800
    while len(out) < length:
        r = rng.next()
        if kind == 3 and len(out) >= next_reset:
            out += bytes(5)
            next_reset = len(out) + 200 + rng.next() % 800
        if kind in (2, 5):
            sel = (r >> 8) & 7
            out.append(0x00 if sel == 0 else 0xFF if sel == 1 else r & 0xFF)
        else:
            out.append(r & 0xFF)
    return bytes(out[:length])


def crc_of(px):
    return zlib.crc32(struct.pack(">256I", *[0xFF000000 | v for v in px])) & 0xFFFFFFFF


def load_decoder(ref_dir):
    spec = importlib.util.spec_from_file_location("ilo2_dvc", ref_dir + "/ilo2/dvc.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def new_decoder(dvc, events, buffer_size=100000):
    dvc.NEXT_1[31] = 35
    dec = dvc.DvcDecoder(
        on_block=lambda x, y, px: events.append("B %d %d %08x" % (x, y, crc_of(px))),
        on_resize=lambda w, h: events.append("R %d %d" % (w, h)),
        on_status=lambda f, t: events.append("S %s %s" % (f, str(t).encode("utf-8").hex())),
        on_refresh_request=lambda: events.append("F"),
        on_seize=lambda: events.append("Z"),
        on_change_key=lambda: events.append("K"),
    )
    dec.video_detected = False
    dec.cmd_p_buff = [0] * buffer_size
    return dec


def run_stream(dvc, data):
    events = []
    dec = new_decoder(dvc, events)
    for b in data:
        dec.feed(b)
    return events


def firmware(cmd, params=()):
    bits = [1, 0, 1, 1, 1]
    for p in params:
        bits += field(p, 8) + [1]
    return bits + field(cmd, 8) + [0]


def snippet(rng):
    pick = rng.next() % 24
    if pick == 0:
        return [1, 0, 1, 1, 0, 0] + field(1 + rng.next() % 20, 7) + field(rng.next() % 15, 7) + field(rng.next() % 16, 4)
    if pick == 1:
        return [1, 0, 1, 0, 0]
    if pick == 2:
        return [1, 0, 1, 0, 1, 0] + field(rng.next() % 8, 3)
    if pick == 3:
        return [1, 0, 1, 0, 1, 1] + field(rng.next() % 128, 7)
    if pick == 4:
        return [1, 1] + field(rng.next() % 21, 7) + field(rng.next() % 15, 7)
    if pick == 5:
        return [1, 0, 0, 0] + field(rng.next() % 8, 3)
    if pick == 6:
        return [1, 0, 0, 1] + field(rng.next() % 21, 7)
    if pick == 7:
        return [1, 0, 1, 1, 0, 1]
    if pick == 8:
        chan = 1 + rng.next() % 4
        text = [32 + rng.next() % 90 for _ in range(1 + rng.next() % 12)]
        bits = firmware(2) + field(chan, 8)
        for ch in text:
            bits += field(ch, 8)
        return bits + field(0, 8)
    if pick == 9:
        return firmware(3, [rng.next() % 60])
    if pick == 10:
        return firmware(6)
    if pick == 11:
        return firmware(9)
    if pick == 12:
        return firmware(10)
    if pick == 13:
        return firmware(4 + rng.next() % 2)
    if pick == 14:
        return firmware(7 + rng.next() % 2, [rng.next() % 4])
    if pick == 15:
        return firmware(1)
    # Nouveau gris (PIXGREY) puis 255 répétitions (PIXRPTNSTD) : un bloc 16×16 uni complet.
    return [0, 0, 0, 0] + field(rng.next() % 16, 4) + [1, 1] + field(7, 3) + field(255, 8)


def gen_smart(dvc, index):
    rng = SplitMix64(SMART_SEED + index)
    target = 900 + rng.next() % 2400
    out = bytearray(mode_header(2 + rng.next() % 19, rng.next() % 14, rng.next() % 16))
    oracle = new_decoder(dvc, [], 4096)  # flux < 4096 octets : au plus 4096 paramètres firmware
    for b in out:
        oracle.feed(b)
    while len(out) < target:
        if rng.next() % 10 == 0:
            # Remise à zéro (HUNT) : le décodeur repart de START, la séquence insérée est donc toujours valide.
            chunk = bytes([0, 0, 0, 0, 0, 1]) + bits_to_bytes(snippet(rng))
            for b in chunk:
                oracle.feed(b)
            out += chunk
            continue
        chosen = None
        for _ in range(10):
            r = rng.next()
            sel = (r >> 8) & 7
            b = 0x00 if sel == 0 else 0xFF if sel == 1 else r & 0xFF
            trial = copy.deepcopy(oracle)
            trial.feed(b)
            chosen = (b, trial)
            if trial.dvc_decoder_state not in (38, 43):
                break
        out.append(chosen[0])
        oracle = chosen[1]
    return bytes(out)


def summary(events):
    return hashlib.sha256("\n".join(events).encode("utf-8")).hexdigest()


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    dvc = load_decoder(sys.argv[1])
    if len(sys.argv) >= 4 and sys.argv[2] == "--dump":
        for line in run_stream(dvc, gen_stream(int(sys.argv[3]))):
            print(line)
        return
    if len(sys.argv) >= 4 and sys.argv[2] == "--file":
        data = open(sys.argv[3], "rb").read()
        events = run_stream(dvc, data)
        print("0 %d %d %s %s" % (len(data), len(events), summary(events), data.hex()))
        return
    if len(sys.argv) >= 3 and sys.argv[2] == "--smart":
        for i in range(SMART_STREAMS):
            data = gen_smart(dvc, i)
            events = run_stream(dvc, data)
            print("%d %d %d %s %s" % (i, len(data), len(events), summary(events), data.hex()))
        return
    for i in range(STREAMS):
        data = gen_stream(i)
        events = run_stream(dvc, data)
        print("%d %d %d %s" % (i, len(data), len(events), summary(events)))


if __name__ == "__main__":
    main()
