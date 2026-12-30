# Headless Firefox for the embed SDK acceptance matrix.
#
# The Node harness starts this image with a throwaway profile bind-mounted at
# /profile and a random host port published to container port 2828. Firefox
# itself listens for Marionette on 127.0.0.1:2829 inside the container; the
# entrypoint relays the published port to it with socat because Marionette
# binds loopback only. The relay only carries the local acceptance traffic.
FROM debian:bookworm-slim

ENV DEBIAN_FRONTEND=noninteractive \
    HOME=/tmp \
    MOZ_HEADLESS=1 \
    MOZ_DISABLE_CONTENT_SANDBOX=1 \
    MOZ_DISABLE_GMP_SANDBOX=1 \
    MOZ_DISABLE_RDD_SANDBOX=1 \
    MOZ_DISABLE_SOCKET_PROCESS_SANDBOX=1

RUN apt-get update \
    && apt-get install -y --no-install-recommends firefox-esr socat ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && printf '%s\n' \
        '#!/bin/sh' \
        'set -eu' \
        'socat TCP-LISTEN:2828,fork,reuseaddr TCP:127.0.0.1:2829 &' \
        'exec firefox-esr "$@"' \
        > /usr/local/bin/firefox-marionette \
    && chmod 0755 /usr/local/bin/firefox-marionette

# Acceptance-only container: no application code, credentials or tokens are
# baked into the image. The profile and page URL arrive at run time.
ENTRYPOINT ["/usr/local/bin/firefox-marionette"]
