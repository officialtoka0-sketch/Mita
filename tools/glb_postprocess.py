"""Pure-python GLB tweak: soft decals (eyes, brows, lashes, nose) stay BLEND, everything else that is blended becomes MASK
(stable depth sorting on phones)."""
import json, struct, sys

DECALS = ("Eyebrows", "Nose", "Eyeline", "EyeL", "EyeR", "Eyewhites", "Tear", "Gag")

def postprocess(path):
    b = open(path, "rb").read()
    jl = struct.unpack("<I", b[12:16])[0]
    j = json.loads(b[20:20 + jl])
    changed = 0
    for m in j.get("materials", []):
        if m.get("alphaMode") == "BLEND" and not any(k in m.get("name", "") for k in DECALS):
            m["alphaMode"] = "MASK"; m["alphaCutoff"] = 0.5; changed += 1
    js = json.dumps(j, separators=(",", ":")).encode()
    js += b" " * ((4 - len(js) % 4) % 4)
    rest = b[20 + jl:]
    out = b[:12] + struct.pack("<I", len(js)) + b[16:20] + js + rest
    out = out[:8] + struct.pack("<I", len(out)) + out[12:]
    open(path, "wb").write(out)
    print("postprocess: materials changed", changed)

if __name__ == "__main__":
    postprocess(sys.argv[1])
