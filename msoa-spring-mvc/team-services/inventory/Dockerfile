FROM python:3.12-slim
WORKDIR /app/inventory-backend
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY . .
RUN python -m grpc_tools.protoc -I. --python_out=. --grpc_python_out=. inventory.proto
EXPOSE 8083 50051
CMD ["python", "start.py"]
