"""Run inside Blender:  blender -b Plana2.blend --python tools/inspect_model.py
Prints bones, shape keys (blend shapes) and texture sizes, so you can check what Mita will be able to animate."""
import bpy

print("\n=== ARMATURES / BONES ===")
for o in bpy.data.objects:
    if o.type == 'ARMATURE':
        names = [b.name for b in o.data.bones]
        print(f"{o.name}: {len(names)} bones")
        print("  ", ", ".join(names[:300]))

print("\n=== SHAPE KEYS ===")
for o in bpy.data.objects:
    if o.type == 'MESH' and o.data.shape_keys:
        keys = [k.name for k in o.data.shape_keys.key_blocks]
        print(f"{o.name}: {len(keys)} keys")
        print("  ", ", ".join(keys[:300]))

print("\n=== TEXTURES ===")
tot = 0
for im in bpy.data.images:
    if im.size[0] and im.name not in ("Render Result", "Viewer Node"):
        mb = im.size[0] * im.size[1] * 4 / 1048576
        tot += mb
        print(f"{im.name}: {im.size[0]}x{im.size[1]} (~{mb:.1f} MB in RAM)")
print(f"total ~{tot:.0f} MB uncompressed")
