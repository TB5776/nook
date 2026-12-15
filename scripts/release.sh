#!/usr/bin/env bash
# Cuts a new Nook release: bumps the version, builds the app, and publishes it to GitHub Releases
# so every installed copy updates itself. Run it from anywhere in the project.
#
#   scripts/release.sh 0.2.0 "What changed in this version"
#
# One-time setup: put your repo in scripts/release.conf, e.g.  REPO=yourname/nook
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"

[ -f scripts/release.conf ] || { echo "Missing scripts/release.conf — copy scripts/release.conf.example and set REPO."; exit 1; }
# shellcheck disable=SC1091
source scripts/release.conf
: "${REPO:?Set REPO=owner/name in scripts/release.conf}"

VERSION="${1:?Usage: scripts/release.sh <version> [notes]}"
NOTES="${2:-Nook $VERSION}"
SOURCE="https://github.com/$REPO/releases/latest/download"
GRADLE=app/build.gradle.kts
UPDATER=app/src/main/java/app/nook/data/Updater.kt

echo "→ Pointing the app at $SOURCE"
sed -i '' "s#const val DEFAULT_SOURCE = \"[^\"]*\"#const val DEFAULT_SOURCE = \"$SOURCE\"#" "$UPDATER"

CUR=$(grep -oE 'versionCode = [0-9]+' "$GRADLE" | grep -oE '[0-9]+')
NEXT=$((CUR + 1))
echo "→ Version $VERSION (build $NEXT, was $CUR)"
sed -i '' "s/versionCode = $CUR/versionCode = $NEXT/" "$GRADLE"
sed -i '' "s/versionName = \"[^\"]*\"/versionName = \"$VERSION\"/" "$GRADLE"

echo "→ Building the release app (this takes a minute)"
./gradlew :app:assembleRelease --console=plain

DIST=dist
rm -rf "$DIST"; mkdir -p "$DIST"
cp app/build/outputs/apk/release/app-release.apk "$DIST/Nook.apk"
SHA=$(shasum -a 256 "$DIST/Nook.apk" | awk '{print $1}')
# Written by Python so quotes and other characters in the notes can't break the JSON.
python3 -c 'import json,sys; print(json.dumps({"versionCode": int(sys.argv[1]), "versionName": sys.argv[2], "sha256": sys.argv[3], "notes": sys.argv[4]}, ensure_ascii=False))' \
  "$NEXT" "$VERSION" "$SHA" "$NOTES" > "$DIST/latest.json"
echo "→ Built $DIST/Nook.apk ($(du -h "$DIST/Nook.apk" | awk '{print $1}')) and $DIST/latest.json"

if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  TARGET=()
  if git rev-parse --git-dir >/dev/null 2>&1; then
    # GPL-3: the published source has to match the app, so commit the version bump and release from that commit.
    echo "→ Committing and pushing the source for $VERSION"
    git add -A
    if command -v gitleaks >/dev/null 2>&1; then
      gitleaks git --staged --no-banner --redact . || { echo "Possible secret in the files to commit; nothing was published." >&2; git reset -q; exit 1; }
    fi
    git commit -q -m "Nook $VERSION" -m "$NOTES" || true
    git -c credential.helper= -c credential.helper='!gh auth git-credential' push -q origin HEAD
    TARGET=(--target "$(git rev-parse HEAD)")
  fi
  echo "→ Publishing v$VERSION to $REPO"
  gh release create "v$VERSION" "$DIST/Nook.apk" "$DIST/latest.json" --repo "$REPO" --title "Nook $VERSION" --notes "$NOTES" ${TARGET[@]+"${TARGET[@]}"}
  echo "✓ Published. Installed copies will update themselves within twelve hours, or straight away from Settings → Device → Updates → Check now."
else
  echo
  echo "gh isn't set up, so the files weren't uploaded. To publish by hand:"
  echo "  1. Go to https://github.com/$REPO/releases/new"
  echo "  2. Tag: v$VERSION"
  echo "  3. Attach both files: $DIST/Nook.apk and $DIST/latest.json"
  echo "  4. Publish the release."
fi
