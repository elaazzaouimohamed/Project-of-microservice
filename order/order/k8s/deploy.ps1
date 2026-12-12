param([switch]$RefreshProxy)
$ErrorActionPreference = 'Stop'
$context = 'kind-orders-lab'
$ns = 'orders-lab'
function K {
    & kubectl --context $context -n $ns @args
    if ($LASTEXITCODE) { throw "kubectl failed: $($args[0])" }
}
if (-not $RefreshProxy) {
    if (-not (K get namespace $ns --ignore-not-found -o name)) { K create namespace $ns }
    if (-not (K get secret orders-db --ignore-not-found -o name)) {
        $password = [guid]::NewGuid().ToString('N')
        K create secret generic orders-db "--from-literal=password=$password"
    }
    K apply -f "$PSScriptRoot/mysql.yaml"
    K rollout status statefulset/orders-mysql --timeout=5m
    K apply -f "$PSScriptRoot/service.yaml"
    K apply -f "$PSScriptRoot/deployment.yaml"
    K rollout status deployment/order --timeout=5m
}
$pods = (K get pods -l app=order -o json | ConvertFrom-Json).items
$weights = @{'orders-lab-worker'=2; 'orders-lab-worker2'=3; 'orders-lab-worker3'=4}
$servers = foreach ($pod in $pods) {
    if ($pod.metadata.deletionTimestamp -or -not ($pod.status.conditions | Where-Object { $_.type -eq 'Ready' -and $_.status -eq 'True' })) { continue }
    $weight = $weights[$pod.spec.nodeName]
    if (-not $weight) { $weight = 1 }
    "    server $($pod.status.podIP):8084 weight=$weight;"
}
if (@($servers).Count -lt 3) { throw 'Wait until three Orders pods are ready before refreshing NGINX.' }
$config = @"
upstream orders {
$($servers -join [Environment]::NewLine)
}
server {
    listen 8084;
    location / {
        proxy_pass http://orders;
        add_header X-Orders-Upstream `$upstream_addr always;
    }
}
"@
$file = [IO.Path]::GetTempFileName()
try {
    [IO.File]::WriteAllText($file,$config)
    K create configmap order-nginx "--from-file=default.conf=$file" --dry-run=client -o yaml | & kubectl --context $context -n $ns apply -f -
    if ($LASTEXITCODE) { throw 'ConfigMap update failed' }
} finally { Remove-Item -LiteralPath $file }
K apply -f "$PSScriptRoot/nginx.yaml"
K rollout restart deployment/order-nginx
K rollout status deployment/order-nginx --timeout=4m
