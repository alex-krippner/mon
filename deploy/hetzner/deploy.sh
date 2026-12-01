#!/usr/bin/env bash
# A rolling deploy of the server image to the app servers (ADR 7). Run from anywhere:
#
#   deploy/hetzner/deploy.sh [tag]        # tag defaults to the current commit
#
# It builds the image here, copies it to each app server over SSH (no registry needed), runs the
# migrations once, then restarts the app servers one at a time, each only after the previous one
# answers /ready again and the load balancer had time to see it. Needs: docker, terraform, jq, ssh
# access as root to the app servers, and /etc/mon/app.env on each of them.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
tag="${1:-$(git -C "$repo" rev-parse --short HEAD)}"
image="mon-server:$tag"
ssh_opts=(-o BatchMode=yes -o StrictHostKeyChecking=accept-new)
# Two failed health checks (10 s apart) take a server out of the load balancer, two passing ones
# bring it back.
lb_settle_seconds=25

hosts=()
while IFS= read -r host; do hosts+=("$host"); done < <(
  terraform -chdir="$here/terraform" output -json app_public_ips | jq -r '.[]'
)
if [[ ${#hosts[@]} -lt 2 ]]; then
  echo "expected at least two app servers, got ${#hosts[@]}" >&2
  exit 1
fi

echo "building $image"
docker build --platform linux/amd64 -t "$image" "$repo/server"

for host in "${hosts[@]}"; do
  echo "copying $image to $host"
  docker save "$image" | gzip | ssh "${ssh_opts[@]}" "root@$host" 'gunzip | docker load'
done

# Once, before any new instance starts. Migrations are expand/contract (ADR 8): the old image keeps
# working on the new schema while the rollout runs.
echo "migrating the database"
ssh "${ssh_opts[@]}" "root@${hosts[0]}" \
  "docker run --rm --env-file /etc/mon/app.env $image python -m mon_server.postgres.migrate"

for host in "${hosts[@]}"; do
  echo "restarting $host"
  ssh "${ssh_opts[@]}" "root@$host" "
    set -e
    cd /opt/mon
    sed -i 's|^MON_IMAGE=.*|MON_IMAGE=$image|' .env
    docker compose up -d
    ip=\$(cat /etc/mon/private_ip)
    for i in \$(seq 1 90); do
      if curl -sf http://\$ip:8080/ready > /dev/null; then exit 0; fi
      sleep 2
    done
    echo 'not ready after 3 minutes' >&2
    docker compose logs --tail 50 api >&2
    exit 1
  "
  echo "$host is ready; waiting ${lb_settle_seconds}s for the load balancer"
  sleep "$lb_settle_seconds"
done

ssh "${ssh_opts[@]}" "root@${hosts[0]}" "docker image prune -af --filter until=168h > /dev/null" || true
echo "deployed $image"
