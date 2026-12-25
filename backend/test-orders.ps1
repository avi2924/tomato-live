$ErrorActionPreference = 'Stop'
$root = 'http://localhost:8080/api'
$seed = '{"riders":0,"restaurants":1,"customers":1,"near":{"lat":12.97,"lng":77.59},"rider_capacity":2}'
$actors = Invoke-RestMethod "$root/eval/actors" -Method Post -ContentType 'application/json' -Body $seed
$headers = @{ Authorization = "Bearer $($actors.customers[0].token)" }
$create = @{
    Uri = "$root/orders"
    Method = 'Post'
    Headers = @{ Authorization = $headers.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString() }
    ContentType = 'application/json'
    Body = (@{
        restaurant_id = $actors.restaurants[0].id
        delivery = @{ lat = 12.975; lng = 77.60 }
        items = @(@{name='Rice';price=125.50;quantity=2})
    } | ConvertTo-Json -Depth 5)
}
$order = Invoke-RestMethod @create
$again = Invoke-RestMethod @create
if (!$order.id -or $order.id -ne $again.id -or $order.total -ne 251 -or $order.status -ne 'PLACED') {
    throw 'Creation or retry failed'
}
Write-Host 'PASS creation, total and idempotent retry'
$url = "$root/orders/$($order.id)"
$restaurant = @{ Authorization = "Bearer $($actors.restaurants[0].token)" }
try {
    Invoke-RestMethod "$url/status" -Headers $restaurant -Method Post -ContentType 'application/json' -Body '{"status":"ACCEPTED"}' | Out-Null
    throw 'Unpaid acceptance unexpectedly succeeded'
} catch {
    if ([int]$_.Exception.Response.StatusCode -ne 409) { throw }
}
Write-Host 'PASS unpaid acceptance blocked'
Invoke-RestMethod "$url/status" -Headers $headers -Method Post -ContentType 'application/json' -Body '{"status":"CANCELLED"}' | Out-Null
$final = Invoke-RestMethod $url -Headers $headers
if ($final.status -ne 'CANCELLED') { throw 'Cancellation failed' }
Write-Host 'PASS cancellation and retrieval'
