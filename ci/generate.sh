#!/bin/sh
# Regenerates .github/workflows/*.yml from ci/workflows.cue.
set -eu
cd "$(dirname "$0")/.."
mkdir -p .github/workflows
for name in $(cue export ./ci -e names --out text); do
    {
        echo "# Generated from ci/workflows.cue by ci/generate.sh. Do not edit."
        cue export ./ci -e "workflows.$name" --out yaml
    } > ".github/workflows/$name.yml"
done
