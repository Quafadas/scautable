#!/usr/bin/env bash
# Build db/test/resources/dacpac-fixture/Fixture.dacpac from its SQL project.
#
#   scripts/build-fixture-dacpac.sh          rebuild and overwrite the committed dacpac
#   scripts/build-fixture-dacpac.sh --check  rebuild and fail if model.xml differs from the committed dacpac
#
# Requires the .NET SDK (8+). The build runs in a temp copy so bin/ and obj/ never land in test resources.
# Only model.xml is compared: the other dacpac entries carry build timestamps.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
fixture_dir="$repo_root/db/test/resources/dacpac-fixture"
committed="$fixture_dir/Fixture.dacpac"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cp -R "$fixture_dir/." "$work/"
rm -f "$work/Fixture.dacpac"
dotnet build "$work/Fixture.sqlproj" -c Release -o "$work/out" -nologo -v quiet
built="$work/out/Fixture.dacpac"

if [[ "${1:-}" == "--check" ]]; then
  [[ -f "$committed" ]] || { echo "No committed dacpac at $committed" >&2; exit 1; }
  unzip -p "$committed" model.xml >"$work/committed-model.xml"
  unzip -p "$built" model.xml >"$work/built-model.xml"
  if ! diff -u "$work/committed-model.xml" "$work/built-model.xml"; then
    echo "Fixture.dacpac is stale: run scripts/build-fixture-dacpac.sh and commit the result." >&2
    exit 1
  fi
  echo "Fixture.dacpac model.xml is up to date."
else
  cp "$built" "$committed"
  echo "Wrote $committed"
fi
