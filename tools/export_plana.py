"""Builds the phone-friendly GLB of the bundled model (Plana2.blend, Koikatsu/KKBP + Rigify rig).

    python export_plana.py Plana2.blend plana.glb 1024        (with the `bpy` pip package, Python 3.11)
    blender -b Plana2.blend --python tools/export_plana.py -- plana.glb 1024

What it does (Filament on phones allows max 256 joints per skin, the original rig has 1675 bones):
  1. keeps only the visible body/clothes/hair meshes (no widgets, outline shells, hidden gag/NSFW helper meshes)
  2. builds a clean skeleton (~170 bones): body, fingers, skirt, hair, eyes; face micro-bones and twist bones are
     merged into their parents, vertex weights are merged accordingly
  3. rebuilds materials as plain texture + alpha (the toon shaders cannot be exported to glTF), textures downscaled
  4. exports GLB with skin + shape keys (blend shapes) in REST pose
"""
import sys, re, os
import bpy
import numpy as np

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else sys.argv[1:]
if argv and argv[0].endswith(".blend"):
    bpy.ops.wm.open_mainfile(filepath=argv[0]); argv = argv[1:]
OUT = argv[0] if argv else "plana.glb"
MAXTEX = int(argv[1]) if len(argv) > 1 else 1024

rig = bpy.data.objects["RIG-Armature"]
rig.data.pose_position = 'REST'
bpy.context.view_layer.update()

SKIP = ("WGT", "Widget", "Bonely", "Gag", "Tears", "Tongue")  # Tears / Gag are re-added explicitly below
meshes = [o for o in bpy.data.objects if o.type == 'MESH' and not o.name.startswith(SKIP)
          and any(m.type == 'ARMATURE' for m in o.modifiers)]
print("MESHES", [o.name for o in meshes])

# ───────────── 0. tears + generated gag eyes ─────────────
# Koikatsu picks gag sprites in its shader (and the sprite images are not packed in the .blend), which glTF cannot
# express. So: tears are used as they are, and three simple gag overlays (hearts / spirals / sparkles) are generated.
# Each overlay mesh gets a shape key "MitaHide_<CHANNEL>" (collapses the mesh, default weight 1); the app sets it to
# 0 while the matching expression is active.
import bmesh
from PIL import Image, ImageDraw
import math, tempfile

def add_hide_key(o, channel):
    if o.data.shape_keys is None: o.shape_key_add(name="Basis", from_mix=False)
    k = o.shape_key_add(name="MitaHide_" + channel, from_mix=False)
    pts = np.array([v.co[:] for v in o.data.vertices]); c = pts.mean(0)
    for d in k.data: d.co = c
    k.value = 1.0

_body = bpy.data.objects["Body"]
_co = np.array([v.co[:] for v in _body.data.vertices])
_eyeb = rig.data.bones["Left Eye"].head_local
_sel = (abs(_co[:, 0]) > 0.005) & (abs(_co[:, 0]) < 0.06) & (abs(_co[:, 2] - _eyeb[2]) < 0.03) & (_co[:, 1] < 0.0)
FACE_FRONT_Y = float(_co[_sel, 1].min())          # lashes / lids: the most forward point of the face near the eyes
print("FACE_FRONT_Y", FACE_FRONT_Y)

tears_obj = bpy.data.objects.get("Tears")
extra_meshes = []
if tears_obj is not None:
    tears_obj.hide_set(False); tears_obj.hide_viewport = False
    # the tears mesh sits inside the cheeks: move it (basis and every key) in front of the face
    for k in tears_obj.data.shape_keys.key_blocks:
        for d in k.data: d.co.y -= 0.016
    for v in tears_obj.data.vertices: v.co.y -= 0.016
    add_hide_key(tears_obj, "TEAR"); extra_meshes.append(tears_obj)

# --- tear streams: a decal grid that hugs the cheeks, with two blue tear tracks drawn on it ---
def make_tear_streams():
    X0, X1, Z0, Z1 = -0.064, 0.064, 1.168, 1.262
    NX, NZ = 32, 18
    bm = bmesh.new(); uvl = bm.loops.layers.uv.new("UVMap")
    grid = []
    front = _co[_co[:, 1] < 0.0]
    for iz in range(NZ + 1):
        row = []
        for ix in range(NX + 1):
            x = X0 + (X1 - X0) * ix / NX; z = Z0 + (Z1 - Z0) * iz / NZ
            m = front[(abs(front[:, 0] - x) < 0.007) & (abs(front[:, 2] - z) < 0.007)]
            y = (float(m[:, 1].min()) if len(m) else FACE_FRONT_Y + 0.02) - 0.003
            row.append(bm.verts.new((x, y, z)))
        grid.append(row)
    for iz in range(NZ):
        for ix in range(NX):
            f = bm.faces.new((grid[iz][ix], grid[iz][ix + 1], grid[iz + 1][ix + 1], grid[iz + 1][ix]))
            for l in f.loops:
                l[uvl].uv = ((l.vert.co.x - X0) / (X1 - X0), (l.vert.co.z - Z0) / (Z1 - Z0))
    me = bm.to_mesh if False else bpy.data.meshes.new("TearStreams"); bm.to_mesh(me); bm.free()
    o = bpy.data.objects.new("TearStreams", me); bpy.context.scene.collection.objects.link(o)
    o.vertex_groups.new(name="DEF-Head").add(list(range(len(me.vertices))), 1.0, 'REPLACE')
    W = H = 512
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    def px(x, z): return ((x - X0) / (X1 - X0) * W, (1 - (z - Z0) / (Z1 - Z0)) * H)
    for sign in (1, -1):
        ex = 0.039 * sign
        pts = []
        for i in range(60):
            t = i / 59; z = 1.254 - t * 0.080; x = ex + sign * 0.004 * math.sin(t * 5) + sign * 0.006 * t
            pts.append(px(x, z))
        for k, (col, w) in enumerate((((90, 160, 255, 210), 16), ((150, 210, 255, 235), 9), ((255, 255, 255, 235), 3))):
            off = -2 * k
            d.line([(a + off, b) for a, b in pts[:52]], fill=col, width=w, joint="curve")
        ex_px, ex_py = pts[-1]
        d.ellipse([ex_px - 12, ex_py - 12, ex_px + 12, ex_py + 14], fill=(110, 180, 255, 230)); d.ellipse([ex_px - 5, ex_py - 7, ex_px - 1, ex_py - 1], fill=(255, 255, 255, 240))
        for k in range(4):                                    # sparkles at the eye
            a = k * 1.6 + sign; r = 22; cx, cy = px(ex, 1.252)
            d.ellipse([cx + r * math.cos(a) - 3, cy + r * math.sin(a) - 3, cx + r * math.cos(a) + 3, cy + r * math.sin(a) + 3], fill=(255, 255, 255, 230))
    path = os.path.join(tempfile.mkdtemp(), "tear_streams.png"); img.save(path)
    mat = bpy.data.materials.new("KK Tear Streams"); mat.use_nodes = True
    tex = mat.node_tree.nodes.new('ShaderNodeTexImage'); tex.image = bpy.data.images.load(path); tex.image.alpha_mode = 'STRAIGHT'
    me.materials.append(mat)
    add_hide_key(o, "TEAR")
    return o

extra_meshes.append(make_tear_streams())

gag = bpy.data.objects.get("Gag Eyes")
if gag is not None:
    # The strip has two UV islands: x>0 (character's left eye) -> u 0.51..0.99, x<0 -> u 0.01..0.49, v 0.06..0.95.
    # Physical size of one island: ~5 cm x 5 cm, i.e. u scale ~9.56 and v scale ~18.7 per metre.
    S = 1024
    ISLANDS = [(0.748, 0.5), (0.249, 0.5)]            # (u, v) centre of each eye
    R = 0.0215                                         # sprite radius in metres
    rx, ry = R * 9.56 * S, R * 18.7 * S

    def heart(d, cx, cy, r, col):
        pts = []
        for i in range(120):
            t = i / 120 * 2 * math.pi
            x = 16 * math.sin(t) ** 3
            y = 13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)
            pts.append((cx + x / 17 * r, cy - y / 17 * r))
        d.polygon(pts, fill=col)
    def spiral(d, cx, cy, r, col, w):
        pts = [(cx + r * (t / 6.28 / 3.2) * math.cos(t), cy + r * (t / 6.28 / 3.2) * math.sin(t)) for t in np.linspace(0, 6.28 * 3.2, 240)]
        d.line(pts, fill=col, width=w, joint="curve")
    def sparkle(d, cx, cy, r, col):
        k = 0.22
        d.polygon([(cx, cy - r), (cx + r * k, cy - r * k), (cx + r, cy), (cx + r * k, cy + r * k), (cx, cy + r), (cx - r * k, cy + r * k), (cx - r, cy), (cx - r * k, cy - r * k)], fill=col)

    def sprite(ch):
        N = 600; im = Image.new("RGBA", (N, N), (0, 0, 0, 0)); d = ImageDraw.Draw(im); c = N / 2; r = N * 0.46
        if ch == "HEART":
            heart(d, c, c + r * 0.05, r, (255, 70, 125, 255)); heart(d, c - r * 0.28, c - r * 0.3, r * 0.26, (255, 255, 255, 235))
        elif ch == "SPIRAL":
            d.ellipse([c - r, c - r, c + r, c + r], fill=(255, 255, 255, 255)); spiral(d, c, c, r * 0.92, (40, 40, 70, 255), int(r * 0.12))
        else:
            d.ellipse([c - r, c - r, c + r, c + r], fill=(70, 120, 255, 255))
            sparkle(d, c, c, r * 0.85, (255, 255, 255, 255)); sparkle(d, c + r * 0.4, c - r * 0.45, r * 0.32, (255, 240, 150, 255))
        return im.resize((max(2, int(2 * rx)), max(2, int(2 * ry))), Image.LANCZOS)

    tmp = tempfile.mkdtemp()
    for ch in ("HEART", "SPIRAL", "STAR"):
        img = Image.new("RGBA", (S, S), (0, 0, 0, 0)); sp = sprite(ch)
        for (u, v) in ISLANDS:
            img.alpha_composite(sp, (int(u * S - sp.width / 2), int((1 - v) * S - sp.height / 2)))
        path = os.path.join(tmp, f"gag_{ch.lower()}.png"); img.save(path)
        # object: copy of the strip with a single material slot, no shape keys
        o = gag.copy(); o.data = gag.data.copy(); o.name = "Gag" + ch.title()
        bpy.context.scene.collection.objects.link(o)
        o.shape_key_clear() if o.data.shape_keys else None
        bm = bmesh.new(); bm.from_mesh(o.data)
        bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.material_index != 0], context='FACES')
        bm.to_mesh(o.data); bm.free()
        for v in o.data.vertices: v.co.y = FACE_FRONT_Y - 0.004      # flat plane just in front of the face
        o.data.materials.clear()
        mat = bpy.data.materials.new("KK Gag " + ch.title()); mat.use_nodes = True
        tex = mat.node_tree.nodes.new('ShaderNodeTexImage'); tex.image = bpy.data.images.load(path); tex.image.alpha_mode = 'STRAIGHT'
        o.data.materials.append(mat)
        for p in o.data.polygons: p.material_index = 0
        o.hide_set(False); o.hide_viewport = False
        add_hide_key(o, "GAG_" + ch); extra_meshes.append(o)
        print("GAG overlay", o.name, len(o.data.polygons), "faces")
    gag.hide_set(True)
meshes += extra_meshes
print("MESHES+", [o.name for o in meshes])

# ───────────── 1. which bones are kept ─────────────
used = set()
for o in meshes:
    names = {g.index: g.name for g in o.vertex_groups}
    for v in o.data.vertices:
        for g in v.groups:
            if g.weight > 0.001 and names[g.group] in rig.data.bones and rig.data.bones[names[g.group]].use_deform: used.add(names[g.group])
bones = rig.data.bones
TWIST = re.compile(r"^DEF-(Left|Right) (arm|elbow|knee|leg)\.\d+$")
CORE = ["DEF-Hips", "DEF-Spine", "DEF-Chest", "DEF-Upper Chest", "DEF-Neck", "DEF-Head"]
for s in ("Left", "Right"):
    CORE += [f"DEF-{s} arm", f"DEF-{s} elbow", f"DEF-{s} wrist", f"DEF-{s} leg", f"DEF-{s} knee", f"DEF-{s} ankle", f"DEF-{s} toe"]
keep = set(b for b in CORE if b in bones)
for n in used:
    if n in bones and ((n.startswith("DEF-") and not TWIST.match(n)) or n in ("Left Eye", "Right Eye")):
        keep.add(n)
print("KEEP", len(keep))

def target_for(name):
    if name in keep: return name
    m = TWIST.match(name)
    if m: return re.sub(r"\.\d+$", "", name)
    if name in bones:
        x = bones[name].parent
        while x:
            if x.name in keep: return x.name
            x = x.parent
    low = name.lower()
    side = "Left" if re.search(r"(_l$|\.l$| l$|left)", low) else "Right" if re.search(r"(_r$|\.r$| r$|right)", low) else None
    if re.search(r"hair|plana|ribbon|eye|mouth|mayu|cheek|chin|ear|nose|face|head|tang|tooth|halo", low): return "DEF-Head"
    if re.search(r"hand|wrist|palm|finger|thumb", low) and side: return f"DEF-{side} wrist"
    if re.search(r"bust|bnip|mune|shoulder|breast", low): return "DEF-Upper Chest"
    if re.search(r"kneef|knee", low) and side: return f"DEF-{side} knee"
    return "DEF-Hips"

def new_parent(name):
    fixed = {"DEF-Hips": None, "DEF-Spine": "DEF-Hips", "DEF-Chest": "DEF-Spine", "DEF-Upper Chest": "DEF-Chest",
             "DEF-Neck": "DEF-Upper Chest", "DEF-Head": "DEF-Neck", "Left Eye": "DEF-Head", "Right Eye": "DEF-Head"}
    if name in fixed: return fixed[name]
    m = re.match(r"DEF-(Left|Right) (arm|elbow|wrist|leg|knee|ankle|toe)$", name)
    if m:
        s, p = m.groups()
        return {"arm": "DEF-Upper Chest", "elbow": f"DEF-{s} arm", "wrist": f"DEF-{s} elbow", "leg": "DEF-Hips",
                "knee": f"DEF-{s} leg", "ankle": f"DEF-{s} knee", "toe": f"DEF-{s} ankle"}[p]
    # fingers & everything else: nearest kept ancestor in the original rig, otherwise by name
    x = bones[name].parent
    while x:
        if x.name in keep and x.name != name: return x.name
        x = x.parent
    low = name.lower()
    if re.search(r"finger|thumb|palm", low):
        return f"DEF-{'Left' if low.endswith('_l') else 'Right'} wrist"
    if re.search(r"hair|plana|ribbon|halo", low): return "DEF-Head"
    if re.search(r"bust|bnip", low): return "DEF-Upper Chest"
    return "DEF-Hips"

# ───────────── 2. new clean armature ─────────────
bpy.ops.object.select_all(action='DESELECT')
arm_data = bpy.data.armatures.new("MitaRigData")
new_rig = bpy.data.objects.new("MitaRig", arm_data)
bpy.context.scene.collection.objects.link(new_rig)
new_rig.matrix_world = rig.matrix_world.copy()
bpy.context.view_layer.objects.active = new_rig
bpy.ops.object.mode_set(mode='EDIT')
eb = {}
for n in sorted(keep, key=lambda s: (len(s))):
    b = bones[n]
    e = arm_data.edit_bones.new(n)
    e.head = b.head_local; e.tail = b.tail_local
    e.roll = 0.0
    e.matrix = b.matrix_local
    e.length = max(b.length, 1e-3)
    eb[n] = e
for n, e in eb.items():
    p = new_parent(n)
    if p and p in eb: e.parent = eb[p]
bpy.ops.object.mode_set(mode='OBJECT')
print("NEW RIG bones", len(arm_data.bones))

# ───────────── 3. re-skin meshes ─────────────
for o in meshes:
    me = o.data
    vg_names = {g.index: g.name for g in o.vertex_groups}
    infl = []
    for v in me.vertices:
        acc = {}
        for g in v.groups:
            if g.weight <= 0.001: continue
            nm = vg_names[g.group]
            # Only DEFORM bones move the mesh in Blender. Weights painted on control/ORG/MCH bones do nothing there, and
            # if they are merged they drag the mesh along with the hips/head (arms that do not follow the arm bones).
            bn = bones.get(nm)
            if bn is None or not bn.use_deform: continue
            t = target_for(nm); acc[t] = acc.get(t, 0.0) + g.weight
        if not acc:                                   # a vertex without any deform weight would collapse to the origin
            acc["DEF-Head" if v.co.z > 1.15 else "DEF-Hips"] = 1.0
        infl.append(acc)
    bpy.context.view_layer.objects.active = o
    o.select_set(True)
    bpy.ops.object.vertex_group_remove(all=True)
    for m in list(o.modifiers):
        o.modifiers.remove(m)
    groups = {}
    for i, acc in enumerate(infl):
        for t, w in acc.items():
            if t not in groups: groups[t] = o.vertex_groups.new(name=t)
            groups[t].add([i], min(1.0, w), 'REPLACE')
    mod = o.modifiers.new("Armature", 'ARMATURE'); mod.object = new_rig
    mw = o.matrix_world.copy()
    o.parent = new_rig; o.matrix_world = mw
    o.select_set(False)
    print("RESKIN", o.name, len(groups), "groups")

# ───────────── 4. textures + simple materials ─────────────
for im in bpy.data.images:
    if im.size[0] > MAXTEX or im.size[1] > MAXTEX:
        k = MAXTEX / max(im.size)
        im.scale(max(1, int(im.size[0] * k)), max(1, int(im.size[1] * k)))
done = set()
for o in meshes:
    for slot in o.material_slots:
        mat = slot.material
        if not mat or mat.name in done: continue
        done.add(mat.name)
        img = None
        if mat.use_nodes:
            for n in mat.node_tree.nodes:
                if n.type == 'TEX_IMAGE' and n.image:
                    if img is None or "light" in n.image.name: img = n.image
        if mat.name.startswith("KK Tears"):              # the KK tears texture is a shader utility map: use a water-blue film
            mat.use_nodes = True; nt = mat.node_tree; nt.nodes.clear()
            out = nt.nodes.new('ShaderNodeOutputMaterial'); bsdf = nt.nodes.new('ShaderNodeBsdfPrincipled')
            bsdf.inputs['Base Color'].default_value = (0.42, 0.70, 1.0, 1.0); bsdf.inputs['Alpha'].default_value = 0.8
            bsdf.inputs['Roughness'].default_value = 0.1
            nt.links.new(bsdf.outputs['BSDF'], out.inputs['Surface'])
            mat.blend_method = 'BLEND'; mat.use_backface_culling = False
            continue
        has_alpha = False
        if img is not None and img.size[0]:
            px = np.empty(img.size[0] * img.size[1] * 4, dtype=np.float32); img.pixels.foreach_get(px)
            has_alpha = bool(px[3::4].min() < 0.97)
            img.file_format = 'PNG' if has_alpha else 'JPEG'
        mat.use_nodes = True
        nt = mat.node_tree; nt.nodes.clear()
        out = nt.nodes.new('ShaderNodeOutputMaterial'); bsdf = nt.nodes.new('ShaderNodeBsdfPrincipled')
        bsdf.inputs['Roughness'].default_value = 0.85
        for k in ('Specular IOR Level', 'Specular'):
            if k in bsdf.inputs: bsdf.inputs[k].default_value = 0.1
        nt.links.new(bsdf.outputs['BSDF'], out.inputs['Surface'])
        if img is not None:
            tex = nt.nodes.new('ShaderNodeTexImage'); tex.image = img
            nt.links.new(tex.outputs['Color'], bsdf.inputs['Base Color'])
            if has_alpha: nt.links.new(tex.outputs['Alpha'], bsdf.inputs['Alpha'])
        mat.blend_method = 'CLIP' if has_alpha else 'OPAQUE'
        mat.alpha_threshold = 0.5
        mat.use_backface_culling = False
print("MATERIALS", len(done))

# ───────────── 5. export ─────────────
bpy.ops.object.select_all(action='DESELECT')
new_rig.select_set(True)
for o in meshes: o.select_set(True)
bpy.context.view_layer.objects.active = new_rig
wanted = dict(
    filepath=OUT, export_format='GLB', export_yup=True, use_selection=True,
    export_skins=True, export_def_bones=False, export_morph=True, export_morph_normal=False, export_morph_tangent=False,
    export_apply=False, export_animations=False, export_cameras=False, export_lights=False,
    export_image_format='AUTO', export_jpeg_quality=85, export_extras=True,
    export_rest_position_armature=True, export_try_sparse_sk=True, export_draco_mesh_compression_enable=False,
)
props = set(bpy.ops.export_scene.gltf.get_rna_type().properties.keys())
bpy.ops.export_scene.gltf(**{k: v for k, v in wanted.items() if k in props})
print("DONE", OUT, os.path.getsize(OUT) // 1024, "KB")

try:
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    from glb_postprocess import postprocess
    postprocess(OUT)
except Exception as e:
    print("postprocess skipped:", e)
