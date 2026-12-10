ARG BASE=mc-antivpn-bench:dev
FROM ${BASE}
RUN apt-get update \
    && apt-get install -y --no-install-recommends iproute2 \
    && rm -rf /var/lib/apt/lists/*
