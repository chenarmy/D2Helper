FROM node:24-alpine

WORKDIR /app

# Install production dependencies first for better layer caching
COPY server/package.json server/package-lock.json ./server/
RUN cd server && npm ci --omit=dev

# Copy backend source and H5 static assets
COPY server/src ./server/src
COPY web ./web

# Persistent SQLite directory
RUN mkdir -p /app/server/data
VOLUME ["/app/server/data"]

ENV NODE_ENV=production
ENV PORT=3100
ENV HOST=0.0.0.0

EXPOSE 3100

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:3100/api/health || exit 1

CMD ["node", "server/src/index.js"]
