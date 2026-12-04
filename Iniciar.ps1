$ErrorActionPreference = 'Stop'
$address = Get-NetIPAddress -InterfaceAlias 'Wi-Fi' -AddressFamily IPv4 |
    Where-Object { $_.AddressState -eq 'Preferred' -and $_.IPAddress -notlike '169.254.*' } |
    Select-Object -First 1
if (-not $address) { throw 'Conecta el ZenBook al Wi-Fi local antes de abrir el puente.' }
python -B (Join-Path $PSScriptRoot 'puente.py') --interface "$($address.IPAddress)/$($address.PrefixLength)"
exit $LASTEXITCODE
