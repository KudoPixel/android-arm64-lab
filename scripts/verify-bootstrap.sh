#!/usr/bin/env bash
set -euo pipefail
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
export GNUPGHOME="$work/gnupg"
mkdir -m 700 "$GNUPGHOME"
for asset in lumina-signing.asc lumina-bootstrap.tar.zst lumina-bootstrap.tar.zst.sig; do
  curl --fail --location --retry 3 "$LUMINA_RELEASE/$asset" -o "$work/$asset"
done
fingerprint="$(gpg --batch --with-colons --show-keys "$work/lumina-signing.asc" |
  awk -F: '$1=="pub"{primary=1; count++} $1=="fpr" && primary{print $10; primary=0} END{if(count!=1)exit 1}')"
[[ "$fingerprint" =~ ^([A-F0-9]{40}|[A-F0-9]{64})$ ]]
if [[ -n "$LUMINA_SIGNING_FINGERPRINT" ]]; then
  [[ "$fingerprint" == "$(printf '%s' "$LUMINA_SIGNING_FINGERPRINT" | tr '[:lower:]' '[:upper:]')" ]]
else
  echo "::warning::Signing key is authenticated by the repository HTTPS endpoint; configure LUMINA_SIGNING_FINGERPRINT for an independent pin"
fi
gpg --batch --import "$work/lumina-signing.asc"
gpg --batch --verify "$work/lumina-bootstrap.tar.zst.sig" "$work/lumina-bootstrap.tar.zst" \
  2>&1 | tee "$RUNNER_TEMP/diagnostics/bootstrap-signature.log"
echo "fingerprint=$fingerprint" | tee -a "$RUNNER_TEMP/diagnostics/bootstrap-signature.log"
digest="$(sha256sum "$work/lumina-bootstrap.tar.zst" | cut -d' ' -f1)"
echo "sha256=$digest" | tee -a "$RUNNER_TEMP/diagnostics/bootstrap-signature.log" >> "$GITHUB_OUTPUT"
