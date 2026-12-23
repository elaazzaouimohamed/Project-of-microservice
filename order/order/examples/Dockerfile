FROM node:22-alpine
WORKDIR /app
RUN npm install --omit=dev @grpc/grpc-js@1.14.0 @grpc/proto-loader@0.8.0
COPY examples/stubs.mjs examples/grpc-test.mjs ./
COPY src/main/proto/inventory.proto .
CMD ["node","grpc-test.mjs"]
