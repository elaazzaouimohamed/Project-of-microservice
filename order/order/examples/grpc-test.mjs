import './stubs.mjs';
import grpc from '@grpc/grpc-js';
import loader from '@grpc/proto-loader';

const inventory = grpc.loadPackageDefinition(loader.loadSync('inventory.proto')).inventory;
const server = new grpc.Server();
server.addService(inventory.InventoryService.service, {
  async checkAvailability({ request }, done) {
    try {
      const result = await fetch('http://localhost:8082/products/' + request.productId);
      if (!result.ok) return done({code: grpc.status.NOT_FOUND, message: 'Unknown product'});
      const response = await fetch('http://localhost:8083/api/inventory/' + request.productId);
      const {stock} = await response.json();
      done(null, {available: stock >= request.quantity, availableQuantity: stock});
    } catch (error) {
      done({code: grpc.status.UNAVAILABLE, message: error.message});
    }
  }
});
server.bindAsync('0.0.0.0:50051', grpc.ServerCredentials.createInsecure(), error => {
  if (error) throw error;
});
