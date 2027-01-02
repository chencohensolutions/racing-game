#!/usr/bin/env bash
# Rebuilds everything in assets/. Only needed after changing a model, the sky or a material.
# Needs: pip install bpy==5.3.1 numpy, and FILAMENT pointing at the desktop tools of the same
# Filament version as gradle/libs.versions.toml (https://github.com/google/filament/releases).
set -euo pipefail
cd "$(dirname "$0")/.."
: "${FILAMENT:?Set FILAMENT to the folder that holds bin/matc and bin/cmgen}"
PYTHON="${PYTHON:-python3}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

mkdir -p assets/models assets/environment assets/materials
"$PYTHON" tools/models/build_models.py assets/models assets/icons
"$PYTHON" tools/models/build_karts.py assets/models
"$PYTHON" tools/environment/build_sky.py "$work/sky.hdr"
"$FILAMENT/bin/cmgen" --quiet --format=ktx --size=128 --deploy="$work/sky" "$work/sky.hdr" > /dev/null
cp "$work/sky/sky_ibl.ktx" "$work/sky/sky_skybox.ktx" assets/environment/
for material in toy kart building sign bubble; do
    "$FILAMENT/bin/matc" --platform mobile --api opengl --api vulkan --optimize-size \
        --output "assets/materials/$material.filamat" "tools/materials/$material.mat"
done
