"""Export the model to a phone-friendly GLB (skeleton + skinning + shape keys, smaller textures).

    blender -b Plana2.blend --python tools/export_glb.py -- Plana.glb 1024

Second argument = max texture size in pixels (default 1024). Lower it (512) if the GLB is still too big."""
import sys
import bpy

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
out = argv[0] if argv else "mita_model.glb"
max_tex = int(argv[1]) if len(argv) > 1 else 1024

# 1) shrink textures
for im in bpy.data.images:
    if im.size[0] > max_tex or im.size[1] > max_tex:
        k = max_tex / max(im.size[0], im.size[1])
        im.scale(max(1, int(im.size[0] * k)), max(1, int(im.size[1] * k)))
        print("scaled", im.name, "->", im.size[0], "x", im.size[1])

# 2) make sure everything is visible / selectable for the exporter
for o in bpy.data.objects:
    o.hide_set(False) if hasattr(o, "hide_set") else None

wanted = dict(
    filepath=out, export_format='GLB', export_yup=True,
    export_skins=True, export_morph=True, export_morph_normal=False, export_morph_tangent=False,
    export_apply=False,              # modifiers must NOT be applied, otherwise shape keys are lost
    export_animations=False, export_cameras=False, export_lights=False,
    export_image_format='AUTO', export_jpeg_quality=85, export_extras=True,
    use_selection=False, export_draco_mesh_compression_enable=False,
)
props = set(bpy.ops.export_scene.gltf.get_rna_type().properties.keys())
kwargs = {k: v for k, v in wanted.items() if k in props}
print("exporting with", kwargs)
bpy.ops.export_scene.gltf(**kwargs)
print("DONE ->", out)
