# syntax=docker/dockerfile:1
# Build context: REPOSITORY ROOT
#   docker build -f apps/web/Dockerfile -t school-web:local .

ARG NODE_VERSION=26

# ---- prune: reduce the monorepo to school-web and the workspaces it needs ----
FROM node:${NODE_VERSION}-slim AS prune
WORKDIR /repo
COPY . .
# Install the exact turbo version pinned in the root package.json.
RUN npm install --global --no-audit --no-fund \
      "turbo@$(node -p "require('./package.json').devDependencies.turbo")" \
    && turbo prune school-web --docker

# ---- build ----
FROM node:${NODE_VERSION}-slim AS build
WORKDIR /repo
ENV NEXT_TELEMETRY_DISABLED=1 \
    TURBO_TELEMETRY_DISABLED=1 \
    CI=true

# 1. Install dependencies. This layer is reused until a package.json or the lockfile changes.
COPY --from=prune /repo/out/json/ ./
COPY --from=prune /repo/out/package-lock.json ./package-lock.json
RUN npm ci --no-audit --no-fund

# 2. Copy the pruned sources and build.
# NEXT_PUBLIC_* values are fixed into the browser code and the Content-Security-Policy at BUILD time: setting them when the
# container starts changes nothing. images.yml passes them (docs/ops/Runbook.md section 9.1); empty keeps the local defaults.
#   NEXT_PUBLIC_REALTIME_URL  wss://<api host>/ws  (live notifications and messages; without it the browser tries ws://localhost:8180)
#   NEXT_PUBLIC_UPLOAD_MODE   direct (default) or proxy
ARG NEXT_PUBLIC_REALTIME_URL=""
ARG NEXT_PUBLIC_UPLOAD_MODE=""
ENV NEXT_PUBLIC_REALTIME_URL=${NEXT_PUBLIC_REALTIME_URL} \
    NEXT_PUBLIC_UPLOAD_MODE=${NEXT_PUBLIC_UPLOAD_MODE}
COPY --from=prune /repo/out/full/ ./
RUN mkdir -p apps/web/public \
    && npx turbo run build --filter=school-web

# ---- runtime: Next.js standalone server only ----
FROM node:${NODE_VERSION}-slim AS runtime
# Security fixes of Debian packages (glibc, zstd, ...) reach the distribution before a new node image does, so the runtime takes
# them at build time (image-scan.yml fails on a HIGH or CRITICAL finding with a fix). The server never runs npm, so the copy of
# npm that ships with the base image (and its own tar and other packages) is removed: less to patch, less to attack.
RUN apt-get update \
    && apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/* \
    && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack \
              /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    PORT=3000 \
    HOSTNAME=0.0.0.0
WORKDIR /app

# Standalone output mirrors the monorepo layout: the server is apps/web/server.js.
COPY --from=build --chown=node:node /repo/apps/web/.next/standalone ./
COPY --from=build --chown=node:node /repo/apps/web/.next/static ./apps/web/.next/static
COPY --from=build --chown=node:node /repo/apps/web/public ./apps/web/public

USER node
EXPOSE 3000
CMD ["node", "apps/web/server.js"]
