param([switch]$Full)
# Run after docker compose up -d --build.
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $port = if ($env:GATEWAY_PORT) { $env:GATEWAY_PORT } else { 8180 }
    $edge = "http://localhost:$port"
    $user = 'smoke-' + [guid]::NewGuid()
    $ready = $false
    for ($i = 0; $i -lt 90; $i++) {
        try {
            $null = Invoke-RestMethod "$edge/api/orders?userId=$user" -TimeoutSec 4
            $ready = $true
            break
        } catch { Start-Sleep -Seconds 2 }
    }
    if (!$ready) { throw 'Gateway ne trouve pas Orders dans Eureka.' }
    $registry = Invoke-RestMethod 'http://localhost:8761/eureka/apps/ORDER' -Headers @{ Accept='application/json' }
    if ('UP' -notin @($registry.application.instance.status)) { throw 'Orders absent du registre.' }

    $sample = Invoke-RestMethod "$edge/api/orders/order-demo-001"
    if ($sample.id -ne 'order-demo-001') { throw 'Commande de d�monstration introuvable via Gateway.' }
    Write-Output "OK | Eureka ORDER UP | Gateway GET /api/orders/order-demo-001 | $($sample.status)"
    if (!$Full) { return }

    $request = @{userId=$user; customer=@{name='Test';address='1 rue Test';city='Rabat'}; items=@(@{productId=1;quantity=100000})}
    try {
        $null = Invoke-RestMethod "$edge/api/orders" -Method Post -ContentType 'application/json' -Body ($request | ConvertTo-Json -Depth 5)
        throw 'La vérification du stock aurait dû refuser la commande.'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 409) { throw }
    }
    $request.items[0].quantity = 1
    $order = Invoke-RestMethod "$edge/api/orders" -Method Post -ContentType 'application/json' -Body ($request | ConvertTo-Json -Depth 5)
    if ($order.status -ne 'PENDING_PAYMENT') { throw 'Création incorrecte.' }
    $paid = Invoke-RestMethod "$edge/api/orders/$($order.id)/status" -Method Patch -ContentType 'application/json' -Body '{"status":"PAID"}'
    if ($paid.status -ne 'PAID') { throw 'Statut PAID attendu.' }
    $cancelled = Invoke-RestMethod "$edge/api/orders/$($order.id)/cancel" -Method Post
    if ($cancelled.status -ne 'CANCELLED') { throw 'Annulation incorrecte.' }

    # Replay the retained events for this test order from the beginning.
    $types = docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:29092 --topic orders --from-beginning --timeout-ms 8000 2>$null |
        ForEach-Object { $e = $_ | ConvertFrom-Json; if ($e.orderId -eq $order.id) { $e.type } }
    foreach ($expected in 'OrderCreated','OrderPaid','OrderCancelled') {
        if ($expected -notin $types) { throw "Événement absent : $expected" }
    }
    $password = if ($env:LAB_RABBIT_PASSWORD) { $env:LAB_RABBIT_PASSWORD } else { 'local-rabbit-test' }
    $auth = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("lab:$password"))
    $headers = @{Authorization="Basic $auth"}
    $api = 'http://localhost:15672/api'
    $queue = Invoke-RestMethod "$api/queues/%2F/shipping_requests" -Headers $headers
    if (!$queue.durable -or $queue.auto_delete) { throw 'La file shipping_requests doit être durable.' }

    # Isolated mailbox: never acknowledge or remove another team's shipment.
    $probe = "shipping-test-$user"
    $uri = "$api/queues/%2F/$probe"
    $opts = @{Headers=$headers; ContentType='application/json'}
    $null = Invoke-RestMethod $uri @opts -Method Put -Body '{"durable":true,"auto_delete":false,"arguments":{}}'
    try {
        $msg = @{messageId=$user;type='ShipmentRequested';orderId=$order.id;address='1 rue Test'} | ConvertTo-Json -Compress
        $body = @{routing_key=$probe;properties=@{delivery_mode=2};payload=$msg;payload_encoding='string'} | ConvertTo-Json
        $sent = Invoke-RestMethod "$api/exchanges/%2F/amq.default/publish" @opts -Method Post -Body $body
        if (!$sent.routed) { throw 'Message RabbitMQ non routé.' }
        $delivery = Invoke-RestMethod "$uri/get" @opts -Method Post -Body '{"count":1,"ackmode":"ack_requeue_false","encoding":"auto","truncate":10000}'
        if (($delivery[0].payload | ConvertFrom-Json).messageId -ne $user) { throw 'Message RabbitMQ incorrect.' }
    } finally { $null = Invoke-RestMethod $uri -Headers $headers -Method Delete }
    Write-Output "OK | Eureka, Gateway, stock, cycle Orders, rejeu Kafka et livraison RabbitMQ | $($order.id)"
} finally { Pop-Location }
