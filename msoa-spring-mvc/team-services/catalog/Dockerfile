FROM node:22-trixie-slim

ENV NODE_ENV=production
WORKDIR /app

# Copy dependency manifests first so Docker can cache this layer.
COPY package*.json ./
RUN npm ci --omit=dev

# Application source only; .dockerignore excludes local DBs and secrets.
COPY . .
RUN mkdir -p /app/data

EXPOSE 8082
CMD ["npm", "start"]
