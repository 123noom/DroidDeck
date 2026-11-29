#!/usr/bin/env bash
set -euo pipefail
. tools/linuxfs/debian-image.env
image=public.ecr.aws/docker/library/debian:bullseye
# cn39: 预制镜像只发布在上游仓库，fork 上没有 release。
# 原来只查 $GITHUB_REPOSITORY（= fork），永远 404，于是每次都回退到 ECR，
# 而 ECR 一限流整个 prepare 就挂。先试上游，再试本仓库。
fetched=0
for repo in Droid-Deck/DroidDeck "$GITHUB_REPOSITORY"; do
  if gh release download "$DEBIAN_IMAGE_TAG" -R "$repo" -p "$DEBIAN_IMAGE_ASSET" -O /tmp/debian-image.tar.zst 2>/dev/null \
     && { [ -z "$DEBIAN_IMAGE_SHA256" ] || echo "$DEBIAN_IMAGE_SHA256  /tmp/debian-image.tar.zst" | sha256sum -c -; }; then
    zstd -dc /tmp/debian-image.tar.zst | docker load
    rm -f /tmp/debian-image.tar.zst
    fetched=1
    break
  fi
done
if [ "$fetched" = 0 ]; then
  echo "::warning::the hosted Debian image could not be fetched; pulling from the registry instead"
  for attempt in 1 2 3 4 5; do
    docker pull "$image" && break
    [ "$attempt" -lt 5 ] || { echo "::error::could not pull $image after $attempt attempts"; exit 1; }
    echo "pull attempt $attempt failed (registry busy?); retrying in $((attempt * 30)) s"
    sleep $((attempt * 30))
  done
fi
docker image ls "$image"
