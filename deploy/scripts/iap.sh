#!/usr/bin/env bash
# gcloud compute ssh/scp to the environment VM through IAP, retrying connection failures (exit 255,
# e.g. a fresh OS Login key not yet propagated) up to 3 times. Used by the deployment workflow.
#
# Usage: iap.sh ssh '<remote command>'
#        iap.sh scp <local-path> <remote-path>
# Env: VM_NAME, VM_ZONE (and gcloud credentials with IAP tunnel + OS Login on the VM).
set -uo pipefail

: "${VM_NAME:?}" "${VM_ZONE:?}"
common=(--zone "$VM_ZONE" --tunnel-through-iap --quiet --strict-host-key-checking=no --ssh-key-expire-after=1h)

case ${1:-} in
  ssh) [ $# -eq 2 ] || exit 2; run() { gcloud compute ssh "$VM_NAME" "${common[@]}" --ssh-flag=-oServerAliveInterval=30 --command "$2"; } ;;
  scp) [ $# -eq 3 ] || exit 2; run() { gcloud compute scp "${common[@]}" --recurse "$2" "$VM_NAME:$3"; } ;;
  *) echo "usage: $0 ssh '<command>' | scp <local> <remote>" >&2; exit 2 ;;
esac

for attempt in 1 2 3; do
  run "$@"
  status=$?
  [ "$status" -eq 255 ] || exit "$status"
  echo "iap.sh: connection failed (attempt $attempt of 3)" >&2
  sleep $((attempt * 10))
done
exit 255
