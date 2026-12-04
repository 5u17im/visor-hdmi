param([string]$Interfaz)

$ErrorActionPreference = 'Stop'
if (-not $Interfaz) {
    $network = Get-NetIPConfiguration |
        Where-Object { $_.IPv4DefaultGateway -and $_.IPv4Address -and $_.NetAdapter.Status -eq 'Up' } |
        Sort-Object { $_.NetIPv4Interface.InterfaceMetric } |
        Select-Object -First 1
    if (-not $network) { throw 'Conecta el PC a la red local o indica la dirección con -Interfaz.' }
    $address = $network.IPv4Address | Select-Object -First 1
    $Interfaz = "$($address.IPAddress)/$($address.PrefixLength)"
}
python -B (Join-Path $PSScriptRoot 'servidor-local.py') --interface $Interfaz
exit $LASTEXITCODE
