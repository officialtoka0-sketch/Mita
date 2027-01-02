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
    # KHR_materials_specular (written by Blender) makes Filament pick its heaviest "sheen" ubershader, which does not
    # even link on GPUs with the minimum GLES3 vertex-uniform limit (256) and aborts the process. We do not need it.
    stripped = 0
    for m in j.get("materials", []):
        if "extensions" in m:
            m["extensions"] = {k: v for k, v in m["extensions"].items() if k not in ("KHR_materials_specular", "KHR_materials_ior", "KHR_materials_sheen", "KHR_materials_clearcoat", "KHR_materials_transmission", "KHR_materials_volume", "KHR_materials_emissive_strength")}
            if not m["extensions"]: del m["extensions"]
            stripped += 1
    for key in ("extensionsUsed", "extensionsRequired"):
        if key in j:
            j[key] = [e for e in j[key] if e not in ("KHR_materials_specular", "KHR_materials_ior", "KHR_materials_sheen", "KHR_materials_clearcoat", "KHR_materials_transmission", "KHR_materials_volume", "KHR_materials_emissive_strength")]
            if not j[key]: del j[key]
    # "KK Body": its alpha channel is a Koikatsu utility mask (it cut a black hole in the neck in Filament). Clothes hide the rest.
    for m in j.get("materials", []):
        if m.get("name", "").strip() == "KK Body":
            m["alphaMode"] = "OPAQUE"; m.pop("alphaCutoff", None)
    print("postprocess: material extensions stripped", stripped)
    js = json.dumps(j, separators=(",", ":")).encode()
    js += b" " * ((4 - len(js) % 4) % 4)
    rest = b[20 + jl:]
    out = b[:12] + struct.pack("<I", len(js)) + b[16:20] + js + rest
    out = out[:8] + struct.pack("<I", len(out)) + out[12:]
    open(path, "wb").write(out)
    print("postprocess: materials changed", changed)

if __name__ == "__main__":
    postprocess(sys.argv[1])
