FROM node:24-bookworm-slim
ENV DEBIAN_FRONTEND=noninteractive PUPPETEER_SKIP_DOWNLOAD=true TZ=Africa/Casablanca
RUN apt-get update && apt-get install -y --no-install-recommends chromium fonts-noto-core fonts-noto-color-emoji tzdata ca-certificates tar \
 && rm -rf /var/lib/apt/lists/*
USER 1000
ENV HOME=/home/node FIBER_DATA_DIR=/home/node/data CHROME_PATH=/usr/bin/chromium PORT=7860 \
    FIBER_CHROME_ARGS="--no-sandbox --disable-dev-shm-usage --disable-setuid-sandbox --no-zygote"
WORKDIR /home/node/app
COPY --chown=1000 package.json package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund
COPY --chown=1000 server ./server
EXPOSE 7860
CMD ["node","server/web.cjs"]
