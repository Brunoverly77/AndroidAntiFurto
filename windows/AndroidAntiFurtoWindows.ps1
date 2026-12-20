Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[Windows.Forms.Application]::EnableVisualStyles()

$monitorScript = Join-Path $PSScriptRoot 'ProtecaoWindows.ps1'
. $monitorScript -Acao Painel
$taskName = 'AndroidAntiFurtoWindows-' + [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$background = [Drawing.ColorTranslator]::FromHtml('#10151D')
$surface = [Drawing.ColorTranslator]::FromHtml('#1C2531')
$accent = [Drawing.ColorTranslator]::FromHtml('#82E8BE')
$muted = [Drawing.ColorTranslator]::FromHtml('#BBC9D8')
$appIcon = [Drawing.Icon]::new((Join-Path $PSScriptRoot 'AndroidAntiFurto.ico'))

$form = New-Object Windows.Forms.Form
$form.Text = 'AndroidAntiFurto para Windows'
$form.ClientSize = New-Object Drawing.Size(520, 608)
$form.FormBorderStyle = 'FixedSingle'
$form.MaximizeBox = $false
$form.StartPosition = 'CenterScreen'
$form.BackColor = $background
$form.ForeColor = [Drawing.Color]::White
$form.Font = New-Object Drawing.Font('Segoe UI', 10)
$form.Icon = $appIcon

function Add-Label($Parent, [string]$Text, [int]$X, [int]$Y, [int]$Width, [int]$Height) {
    $label = New-Object Windows.Forms.Label
    $label.Text = $Text
    $label.SetBounds($X, $Y, $Width, $Height)
    $Parent.Controls.Add($label)
    return $label
}

function Add-Button($Parent, [string]$Text, [int]$X, [int]$Y, [int]$Width, [scriptblock]$Click) {
    $button = New-Object Windows.Forms.Button
    $button.Text = $Text
    $button.SetBounds($X, $Y, $Width, 34)
    $button.FlatStyle = 'Flat'
    $button.FlatAppearance.BorderSize = 0
    $button.BackColor = $accent
    $button.ForeColor = $background
    $button.Add_Click($Click)
    $Parent.Controls.Add($button)
    return $button
}

function Add-Card($Page, [string]$Name, [int]$Y, [int]$Height) {
    $card = New-Object Windows.Forms.Panel
    $card.BackColor = $surface
    $card.SetBounds(0, $Y, 472, $Height)
    $Page.Controls.Add($card)
    $heading = Add-Label $card $Name 16 14 440 24
    $heading.ForeColor = $accent
    return $card
}

$shield = New-Object Windows.Forms.PictureBox
$shield.Image = [Drawing.Image]::FromFile((Join-Path $PSScriptRoot 'AndroidAntiFurto.png'))
$shield.SizeMode = 'Zoom'
$shield.SetBounds(24, 22, 42, 42)
$form.Controls.Add($shield)
$title = Add-Label $form 'AndroidAntiFurto' 76 22 420 44
$title.Font = New-Object Drawing.Font('Segoe UI', 20, [Drawing.FontStyle]::Bold)
$title.ForeColor = $accent

$dashboard = New-Object Windows.Forms.Panel
$tests = New-Object Windows.Forms.Panel
foreach ($page in @($dashboard, $tests)) {
    $page.SetBounds(24, 132, 472, 452)
    $form.Controls.Add($page)
}
$tests.Hide()
$dashboardTab = Add-Button $form 'Painel' 24 82 230 { Show-Page $true }
$testsTab = Add-Button $form 'Testes' 266 82 230 { Show-Page $false }
function Show-Page([bool]$IsDashboard) {
    $dashboard.Visible = $IsDashboard
    $tests.Visible = !$IsDashboard
    $dashboardTab.BackColor = if ($IsDashboard) { $accent } else { $surface }
    $testsTab.BackColor = if ($IsDashboard) { $surface } else { $accent }
    $dashboardTab.ForeColor = if ($IsDashboard) { $background } else { $muted }
    $testsTab.ForeColor = if ($IsDashboard) { $muted } else { $background }
}
Show-Page $true

$protection = Add-Card $dashboard 'Proteção automática' 0 138
$monitorStatus = Add-Label $protection '' 16 42 440 28
$monitorButton = Add-Button $protection 'Ativar proteção' 16 82 440 {
    $action = if ($monitorButton.Tag) { 'DesativarInicioAutomatico' } else { 'AtivarInicioAutomatico' }
    try {
        $arguments = '-NoProfile -NonInteractive -WindowStyle Hidden -File "{0}" -Acao {1}' -f $monitorScript, $action
        $operation.Process = Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -ArgumentList $arguments -Verb RunAs -PassThru
        $monitorButton.Enabled = $false
        $dashboardResult.Text = 'Atualizando início automático…'
    } catch {
        $dashboardResult.Text = 'O Windows não autorizou a alteração da proteção.'
    }
}

$permissions = Add-Card $dashboard 'Permissões' 152 112
[void](Add-Button $permissions 'Autorizar localização' 16 56 440 {
    $dashboardResult.Text = 'Aguardando resposta do Windows…'
    $dashboardResult.Refresh()
    try {
        $messages = @(& $monitorScript -Acao AutorizarLocalizacao 6>&1)
        $dashboardResult.Text = ($messages | ForEach-Object { $_.ToString() }) -join [Environment]::NewLine
    } catch {
        $dashboardResult.Text = 'Localização indisponível. ' + $_.Exception.GetBaseException().Message
    }
})

$telegram = Add-Card $dashboard 'Telegram' 278 112
$botStatus = Add-Label $telegram '' 16 38 440 22
[void](Add-Button $telegram 'Configurar bot' 16 64 440 { Show-BotSettings })
$dashboardResult = Add-Label $dashboard '' 0 401 472 51
$dashboardResult.ForeColor = $muted

function Show-BotSettings {
    $dialog = New-Object Windows.Forms.Form
    $dialog.Text = 'Configurar Telegram'
    $dialog.ClientSize = New-Object Drawing.Size(440, 260)
    $dialog.StartPosition = 'CenterParent'
    $dialog.FormBorderStyle = 'FixedDialog'
    $dialog.MaximizeBox = $false
    $dialog.MinimizeBox = $false
    $dialog.BackColor = $background
    $dialog.ForeColor = [Drawing.Color]::White
    $dialog.Font = $form.Font
    [void](Add-Label $dialog 'ID numérico do chat' 20 20 400 22)
    [void](Add-Label $dialog 'Token do bot' 20 94 400 22)
    $chatField = New-Object Windows.Forms.TextBox
    $tokenField = New-Object Windows.Forms.TextBox
    $tokenField.UseSystemPasswordChar = $true
    $chatField.SetBounds(20, 50, 400, 28)
    $tokenField.SetBounds(20, 124, 400, 28)
    foreach ($field in @($chatField, $tokenField)) {
        $field.BackColor = $surface
        $field.ForeColor = [Drawing.Color]::White
        $dialog.Controls.Add($field)
    }
    $saved = $null
    if (Test-Path -LiteralPath $configPath) {
        try {
            $saved = Import-Clixml -LiteralPath $configPath
            $chatField.Text = $saved.Chat
            $tokenField.AccessibleDescription = 'Deixe vazio para manter o token atual.'
        } catch {}
    }
    $hint = if ($saved) { 'Deixe o token em branco para manter o atual.' } else { 'Use o token fornecido pelo BotFather.' }
    $feedback = Add-Label $dialog $hint 20 158 400 42
    $dialog.AcceptButton = Add-Button $dialog 'Salvar' 20 209 400 {
        try {
            $secret = if ($tokenField.Text) {
                ConvertTo-SecureString $tokenField.Text.Trim() -AsPlainText -Force
            } elseif ($saved) { $saved.Token }
            if (!$secret) { throw 'Informe o token do bot.' }
            Save-TelegramConfig $chatField.Text $secret
            $tokenField.Clear()
            $dialog.DialogResult = 'OK'
        } catch {
            $feedback.Text = $_.Exception.Message
        }
    }
    try {
        if ($dialog.ShowDialog($form) -eq 'OK') {
            $dashboardResult.Text = 'Configuração salva nesta conta do Windows.'
            Update-Status
        }
    } finally { $dialog.Dispose() }
}

$messageCard = Add-Card $tests 'Mensagem de teste' 0 105
$messageButton = Add-Button $messageCard 'Enviar mensagem' 16 52 440 { Start-PanelTest 'Testar' }
$fullCard = Add-Card $tests 'Foto e localização' 119 105
$fullButton = Add-Button $fullCard 'Enviar teste completo' 16 52 440 {
    $choice = [Windows.Forms.MessageBox]::Show($form, 'Enviar uma foto da webcam e a localização deste PC ao seu Telegram?',
        'Teste completo', 'YesNo', 'Question', 'Button2')
    if ($choice -eq 'Yes') { Start-PanelTest 'TestarCompleto' }
}
$resultCard = Add-Card $tests 'Resultado' 238 188
$testResult = Add-Label $resultCard 'Os resultados aparecem aqui.' 16 44 440 128
$testResult.ForeColor = $muted
$operation = @{ Test = $null; Async = $null; Process = $null }

function Start-PanelTest([string]$Action) {
    if (!(Test-Path -LiteralPath $configPath)) {
        $testResult.Text = 'Configure o Telegram primeiro na aba Painel.'
        return
    }
    $worker = [PowerShell]::Create()
    try {
        $null = $worker.AddCommand($monitorScript).AddParameter('Acao', $Action).AddParameter('EnvioConfirmado')
        $operation.Async = $worker.BeginInvoke()
        $operation.Test = $worker
        $messageButton.Enabled = $false
        $fullButton.Enabled = $false
        $testResult.Text = 'Enviando teste ao Telegram…'
    } catch {
        $worker.Dispose()
        $testResult.Text = $_.Exception.Message
    }
}

function Update-Status {
    $botStatus.Text = if (Test-Path -LiteralPath $configPath) { 'Dados do bot salvos' } else { 'Bot ainda não configurado' }
    try {
        $task = Get-ScheduledTask -TaskName $taskName -ErrorAction Stop
        $active = $task.State -ne 'Disabled'
        $monitorStatus.Text = switch ($task.State) {
            'Running' { 'Monitor em execução' }
            'Disabled' { 'Início automático desativado' }
            default { 'Início automático configurado' }
        }
    } catch {
        $active = $false
        $monitorStatus.Text = if ($_.FullyQualifiedErrorId -like 'CmdletizationQuery_NotFound*') {
            'Início automático não configurado'
        } else { 'Estado do monitor indisponível' }
    }
    $monitorButton.Tag = $active
    $monitorButton.Text = if ($active) { 'Desativar proteção' } else { 'Ativar proteção' }
}

$timer = New-Object Windows.Forms.Timer
$timer.Interval = 750
$timer.Add_Tick({
    if ($operation.Process -and $operation.Process.HasExited) {
        $dashboardResult.Text = if ($operation.Process.ExitCode -eq 0) { 'Proteção atualizada.' } else { 'O Windows não conseguiu alterar a proteção.' }
        $operation.Process.Dispose()
        $operation.Process = $null
        $monitorButton.Enabled = $true
        Update-Status
    }
    if ($operation.Test -and $operation.Async.IsCompleted) {
        $worker = $operation.Test
        try { $null = $worker.EndInvoke($operation.Async) } catch {}
        $lines = @($worker.Streams.Information) + @($worker.Streams.Warning) + @($worker.Streams.Error)
        $testResult.Text = if ($lines.Count) {
            ($lines | ForEach-Object { $_.ToString() }) -join [Environment]::NewLine
        } else { 'O teste terminou sem resultado.' }
        $worker.Dispose()
        $operation.Test = $null
        $messageButton.Enabled = $true
        $fullButton.Enabled = $true
    }
})
Update-Status
$timer.Start()
try { [void]$form.ShowDialog() } finally {
    $timer.Dispose()
    if ($operation.Test) { $operation.Test.Dispose() }
    if ($operation.Process) { $operation.Process.Dispose() }
    $shield.Image.Dispose()
    $form.Dispose()
    $appIcon.Dispose()
}
