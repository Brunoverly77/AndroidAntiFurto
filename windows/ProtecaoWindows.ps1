[CmdletBinding()]
param(
    [ValidateSet('Configurar', 'Testar', 'TestarCompleto', 'AutorizarLocalizacao', 'Monitorar', 'AtivarInicioAutomatico', 'DesativarInicioAutomatico', 'Painel')]
    [string]$Acao = 'Monitorar',
    [switch]$EnvioConfirmado
)

$ErrorActionPreference = 'Stop'
$configPath = Join-Path $env:LOCALAPPDATA 'AndroidAntiFurtoWindows\telegram.xml'
. (Join-Path $PSScriptRoot 'EvidenciasWindows.ps1')

if ($Acao -in @('AtivarInicioAutomatico', 'DesativarInicioAutomatico')) {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Abra o Windows PowerShell como administrador na mesma conta que configurou o bot.'
    }
    if ($Acao -eq 'DesativarInicioAutomatico') {
        $taskName = 'AndroidAntiFurtoWindows-' + $identity.User.Value
        $existingTask = Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
        if ($existingTask) {
            Stop-ScheduledTask -InputObject $existingTask
            Unregister-ScheduledTask -InputObject $existingTask -Confirm:$false
        }
        Write-Host 'Inicio automatico desativado.'
        return
    }
    $monitor = Join-Path $PSScriptRoot 'bin\AndroidAntiFurtoMonitor.exe'
    if (!(Test-Path -LiteralPath $monitor -PathType Leaf)) { throw 'Compile o monitor com CompilarWindows.cmd e tente novamente.' }
    $process = Start-Process -FilePath $monitor -ArgumentList '--ativar' -WindowStyle Hidden -PassThru -Wait
    if ($process.ExitCode -ne 0) { throw 'Falha ao configurar o monitor no Agendador.' }
    Write-Host 'Monitor iniciado pelo Agendador. Ele voltara a iniciar quando voce entrar no Windows.'
    return
}

if ($Acao -eq 'AutorizarLocalizacao') {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $locator = [Windows.Devices.Geolocation.Geolocator, Windows.Devices.Geolocation, ContentType=WindowsRuntime]
    $accessType = [Windows.Devices.Geolocation.GeolocationAccessStatus, Windows.Devices.Geolocation, ContentType=WindowsRuntime]
    $access = Wait-WindowsOperation ($locator::RequestAccessAsync()) $accessType 60000
    Write-Host "Permissao retornada pelo Windows: $access"
    if ($access -eq $accessType::Allowed) {
        [void](Get-WindowsPosition)
        Write-Host 'O Windows forneceu uma localizacao recente.'
    }
    return
}

if ($Acao -eq 'Monitorar') {
    $principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
    if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        Write-Host 'Confirme o aviso do Windows para abrir o monitor como administrador.'
        try {
            Start-Process -FilePath "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" `
                -Verb RunAs -ArgumentList @('-NoExit', '-File', ('"' + $PSCommandPath + '"'), '-Acao', 'Monitorar')
        } catch {
            throw 'A janela de administrador nao foi aberta. Aceite o aviso do Windows ou abra o PowerShell como administrador pelo menu Iniciar.'
        }
        return
    }
}

function Send-Telegram([string]$Method, [string[]]$Fields) {
    $token = [Net.NetworkCredential]::new('', $config.Token).Password
    try {
        $curlConfig = 'url = "https://api.telegram.org/bot{0}/{1}"' -f $token, $Method
        $status = $curlConfig | & "$env:SystemRoot\System32\curl.exe" --config - --silent `
            --output NUL --write-out '%{http_code}' --max-time 15 `
            @Fields
        if ($LASTEXITCODE -eq 0 -and $status -eq '200') { return $true }
        if ($status -match '^[45][0-9]{2}$') {
            Write-Warning "Telegram retornou HTTP $status."
        }
        return $false
    } catch {
        # Do not expose the request URI, which contains the bot token.
        return $false
    }
}

function Send-Alert([string]$Message) {
    return Send-Telegram 'sendMessage' @('--data-urlencode', "chat_id=$($config.Chat)", '--data-urlencode', "text=$Message")
}

function Send-Evidence([string]$Label) {
    $evidenceFolder = [IO.Path]::GetDirectoryName($configPath)
    $photo = Join-Path $evidenceFolder ([guid]::NewGuid().ToString('N') + '.jpg')
    try {
        if (!(Save-WindowsPhoto $photo)) { throw 'Imagem vazia.' }
        if (!(Send-Telegram 'sendPhoto' @('--form-string', "chat_id=$($config.Chat)",
                    '--form-string', "caption=$Label Webcam", '--form', "photo=@$photo;type=image/jpeg"))) {
            throw 'O envio da foto falhou.'
        }
        Write-Host 'Foto enviada.'
    } catch {
        Write-Warning ('Webcam indisponivel: ' + $_.Exception.GetBaseException().Message)
        [void](Send-Alert "$Label Foto indisponivel ou envio sem confirmacao.")
    } finally {
        [IO.File]::Delete($photo)
    }
    try {
        $position = Get-WindowsPosition
        if (!$position) { throw 'Sem posicao recente.' }
        $culture = [Globalization.CultureInfo]::InvariantCulture
        $latitude = $position.Latitude.ToString($culture)
        $longitude = $position.Longitude.ToString($culture)
        if (!(Send-Telegram 'sendLocation' @('--data-urlencode', "chat_id=$($config.Chat)",
                    '--data-urlencode', "latitude=$latitude", '--data-urlencode', "longitude=$longitude"))) {
            throw 'O envio da localizacao falhou.'
        }
        Write-Host 'Localizacao enviada.'
    } catch {
        Write-Warning ('Localizacao: ' + $_.Exception.GetBaseException().Message)
        [void](Send-Alert "$Label Localizacao indisponivel ou envio sem confirmacao.")
    }
}

function Save-TelegramConfig([string]$Chat, [Security.SecureString]$Secret) {
    $chat = $Chat.Trim()
    if ($chat -notmatch '^-?[1-9][0-9]{0,15}$') { throw 'ID de chat invalido.' }
    if ([Net.NetworkCredential]::new('', $secret).Password -notmatch '^[0-9]{1,20}:[A-Za-z0-9_-]{20,128}$') {
        throw 'Formato de token invalido.'
    }
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($configPath)) | Out-Null
    [pscustomobject]@{ Chat = $chat; Token = $secret } | Export-Clixml -LiteralPath $configPath
}

if ($Acao -eq 'Painel') { return }
if ($Acao -eq 'Configurar') {
    $chat = Read-Host 'ID numerico do chat do Telegram'
    $secret = Read-Host 'Token do bot' -AsSecureString
    Save-TelegramConfig $chat $secret
    Write-Host 'Configuracao protegida e salva para esta conta do Windows.'
    return
}

if (!(Test-Path -LiteralPath $configPath)) { throw 'Execute primeiro com -Acao Configurar.' }
$config = Import-Clixml -LiteralPath $configPath
if ($Acao -eq 'Testar' -or $Acao -eq 'TestarCompleto') {
    if ($Acao -eq 'TestarCompleto' -and !$EnvioConfirmado -and (Read-Host 'Enviar webcam e localizacao deste PC ao Telegram? Digite SIM') -ne 'SIM') {
        return
    }
    if (!(Send-Alert "[TESTE WINDOWS] Aviso de teste de $env:COMPUTERNAME.")) {
        throw 'O Telegram nao confirmou a mensagem. Confira a internet, o bot e o ID do chat.'
    }
    Write-Host 'O Telegram confirmou a mensagem de teste.'
    if ($Acao -eq 'TestarCompleto') { Send-Evidence '[TESTE WINDOWS]' }
    return
}

try {
    $cursor = [long](Get-WinEvent -LogName Security -MaxEvents 1).RecordId
} catch {
    throw ('O PowerShell esta como administrador, mas o log Security retornou: ' + $_.Exception.Message)
}

$pending = [Collections.Generic.Queue[string]]::new()
Write-Host 'Monitoramento ativo. Use Ctrl+C para parar.'
while ($true) {
    $newest = [long](Get-WinEvent -LogName Security -MaxEvents 1).RecordId
    if ($newest -lt $cursor) { $cursor = 0 }
    $xpath = "*[System[EventID=4625 and EventRecordID>$cursor and EventRecordID<=$newest] and EventData[Data[@Name='LogonType']='2' or Data[@Name='LogonType']='7' or Data[@Name='LogonType']='11' or Data[@Name='LogonType']='13']]"
    try {
        $matches = Get-WinEvent -LogName Security -FilterXPath $xpath -Oldest
    } catch {
        if ($_.FullyQualifiedErrorId -notlike 'NoMatchingEventsFound*') { throw }
        $matches = @()
    }
    foreach ($entry in $matches) {
        $time = $entry.TimeCreated.ToString('dd/MM/yyyy HH:mm:ss')
        $label = "[ALERTA WINDOWS] $time"
        $message = "$label Falha de login ou desbloqueio em $env:COMPUTERNAME."
        if (!(Send-Alert $message)) { $pending.Enqueue($message) }
        Send-Evidence $label
    }
    $cursor = $newest
    while ($pending.Count -gt 0) {
        if (!(Send-Alert ($pending.Peek()))) { break }
        $pending.Dequeue() | Out-Null
    }
    Start-Sleep -Seconds 5
}
