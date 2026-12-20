# AndroidAntiFurto

Aplicativo de segurança pessoal em português, com tema escuro, desenvolvido em Java e layouts XML nativos. Compatível com Android 11 (API 30) ou superior.

## Instalação no Samsung

O APK de debug fica em `app/build/outputs/apk/debug/app-debug.apk`.

1. Habilite **Opções do desenvolvedor** e **Depuração USB** nas configurações do Samsung.
2. Conecte o aparelho desbloqueado por USB e autorize a chave de depuração exibida na tela.
3. No terminal PowerShell do VS Code, na raiz do projeto, execute:

```powershell
& C:\Android\platform-tools\adb.exe devices
& C:\Android\platform-tools\adb.exe install -r .\app\build\outputs\apk\debug\app-debug.apk
```

O APK usa a assinatura de debug para instalação local.

## Configurar alertas no Telegram

1. Abra o [@BotFather](https://t.me/BotFather), envie `/newbot` e guarde o token emitido.
2. Abra a conversa privada com o bot e envie `/start`. Para usar um grupo, adicione o bot ao grupo e envie um comando como `/start@NomeDoSeuBot`. Confirme que o bot pode enviar mensagens ao grupo.
3. Descubra o ID numérico no campo `message.chat.id` da resposta a `getUpdates` na [API oficial do Telegram](https://core.telegram.org/bots/api#getupdates). Consulte a API localmente com o PowerShell abaixo, logo após enviar a mensagem. Se o bot já estiver configurado com um webhook, use um bot dedicado para este app ou obtenha o ID no sistema que recebe o webhook.
4. No app, toque em **Configurar bot**, informe o token e o ID do chat, incluindo o sinal negativo quando houver. Toque em **Salvar** e depois em **Testar mensagem**. Confira se a mensagem chegou à conversa desejada.

```powershell
$botSecret = Read-Host 'Token do bot' -AsSecureString
try {
    $botToken = [System.Net.NetworkCredential]::new('', $botSecret).Password
    $updates = Invoke-RestMethod -Uri ('https://api.telegram.org/bot{0}/getUpdates' -f $botToken)
    $updates.result | ForEach-Object { $_.message.chat } | Select-Object id, type, title
} catch {
    Write-Error 'Falha ao consultar o Telegram. Confira a conexão, o token e se o bot usa webhook.'
} finally {
    Remove-Variable -Name botSecret, botToken, updates -ErrorAction SilentlyContinue
}
```

O token e o ID são criptografados com AES-GCM usando uma chave do Android Keystore. O campo de token é mascarado. A remoção das credenciais no painel apaga a configuração local. Em caso de exposição, revogue o token no BotFather e cadastre o substituto.

Depois de salvar, o Painel mostra o ID do chat e, quando a API responde, o nome do bot. Use **Verificar conexão** para consultar o bot e o chat sem enviar uma mensagem. Use **Editar bot** para alterar o ID ou substituir o token. Deixe o campo do token vazio para manter o valor que já está salvo.

## Usar o painel

- **Permissões** reúne a configuração de administrador, localização precisa em segundo plano, câmera e notificações. Toque em **Configurar permissões** e siga as telas do Android. Para a localização, escolha **Precisa** e **Permitir o tempo todo** quando solicitado. O painel mostra o que está ativo e o que falta.
- O interruptor **Proteção automática**, na aba **Painel**, salva sua escolha. Desligar pausa novos registros de erro de PIN e o envio automático. Permissões, credenciais, histórico e alertas já guardados continuam disponíveis. Ao ligar de novo, o app retoma o envio dos alertas que aguardavam conexão.
- A aba **Testes** mostra o resultado da mensagem, da foto e da localização separadamente. **Testar mensagem** verifica se o bot fala com o chat. **Testar foto e localização** pede confirmação, tenta enviar os dois itens ao Telegram em mensagens separadas e mostra o que funcionou. A foto do teste aparece como prévia em memória, até outro teste ou o fim do processo. Quando a posição chega, a aba exibe as coordenadas, a margem de incerteza estimada e o botão Abrir no mapa para abrir o mesmo pino em um app de mapas. Olhe para a câmera e deixe o app aberto enquanto ele busca a posição.
- **Alerta automático de PIN** é ativado quando você autoriza o administrador. Com a câmera ativa, o app tenta capturar uma foto no momento em que o Android informa o erro de PIN. O aviso, a localização e a foto podem chegar separadamente. O app compara leituras do Android e do GPS, prioriza leituras de até 30 segundos e inclui no Telegram a margem de precisão estimada. Quando falta uma leitura atual, o alerta pode incluir uma posição de até dois minutos de idade, identificada como Última localização conhecida e com o horário da leitura. A notificação **AndroidAntiFurto · foto frontal ativa** oferece a opção **Desligar proteção**. Se o Android interromper o serviço e a proteção continuar ligada, abrir o painel tenta retomar a câmera com as permissões já concedidas. Depois de reiniciar, abra o app uma vez para retomar a câmera. Para retirar o acesso de administrador, desative o AndroidAntiFurto em **Apps de administração do dispositivo** nas configurações do Samsung.
- **Histórico de eventos** guarda até 50 registros no aparelho, incluindo os resultados dos testes. Token, imagens e coordenadas ficam fora do histórico. **Limpar histórico** remove os registros após confirmação.

## Reenvio sem internet

Cada erro de desbloqueio que o Android entrega gera seu próprio alerta. O app tenta enviar o aviso assim que o sistema disponibiliza rede. Se o telefone estiver offline, a fila criptografada guarda o aviso e a foto e a localização obtidas perto da tentativa. Assim que o Android permitir o envio, o app retoma a fila. O horário na mensagem é o da tentativa.

O histórico mostra quando o alerta foi guardado e quando a entrega terminou. A fila é apagada por alerta após a confirmação das partes disponíveis. Um alerta guardado só é enviado ao ID de chat configurado quando a tentativa aconteceu. Em caso de perda de conexão no instante em que o Telegram aceitou uma mensagem, uma nova tentativa pode gerar uma duplicata.

No Telegram, os textos e as legendas de fotos levam a marca **[TESTE]** ou **[ALERTA REAL]**. O pino de localização aparece como resposta à mensagem que identifica o teste ou a tentativa de desbloqueio.

## Localizar pelo Telegram

Depois de uma reinicialização, se a proteção e a câmera estavam autorizadas, o app mostra **Retomar câmera do AndroidAntiFurto** após o primeiro desbloqueio. Toque no aviso para abrir o painel e retomar as fotos. O Android 15 restringe iniciar o serviço de câmera diretamente durante a inicialização.

Use um bot dedicado e configure o ID da sua conversa privada. Com o **Painel** aberto, toque em **Ativar localização pelo Telegram** e confirme. Deixe a **Proteção automática** ligada e confira se a foto frontal está ativa. Depois, da sua própria conta do Telegram em outro aparelho ou no computador, envie **/localizar** na conversa privada com o bot. A resposta recebe a marca **[PEDIDO REMOTO]**.

Para procurar o celular por perto, envie **/localizar vibrar** para pulsos de vibração ou **/localizar som** para tocar o alarme e vibrar. Os dois modos duram até um minuto. A notificação do sinal permite tocar em **Parar som e vibração** no aparelho. As duas opções também pedem foto e localização. O app usa as configurações de alarme do aparelho.

O Samsung precisa estar online e com o serviço de câmera ativo para receber o comando. Pedidos de grupo, mensagens encaminhadas e comandos com mais de cinco minutos são ignorados. O bot dedicado deve ficar sem webhook ou outro programa lendo suas mensagens. Após reiniciar o Samsung, abra o AndroidAntiFurto para retomar o serviço. Para suspender novos pedidos, use **Desativar localização pelo Telegram** no Painel.

## Limitações do Android e do Telegram

O alerta de PIN depende do evento oficial que o Android entrega ao administrador autorizado. O app recebe o aviso de falha sem acesso aos dígitos do PIN. A execução em segundo plano e a obtenção da posição podem sofrer atrasos impostos pelo Android. O funcionamento após reiniciar depende de desbloquear o aparelho pelo menos uma vez. Para a foto frontal automática, o serviço de câmera precisa estar ativo e o Android precisa disponibilizar a câmera com a tela bloqueada. Várias tentativas próximas podem disputar a câmera. Para cada erro recebido, o aviso de texto ainda é enfileirado individualmente. Os envios exigem conexão com a internet e um bot autorizado no chat. O alerta aparece no Telegram e a exibição de uma notificação depende das preferências do destinatário.

## Compilar e testar

Abra a pasta no VS Code. Use JDK 17, SDK API 35, Build Tools 35.0.0 e o Wrapper Gradle 8.9 com Android Gradle Plugin 8.7.0. Se o SDK estiver em outro caminho, ajuste `local.properties` ou configure `ANDROID_HOME`. A compilação usa heap de até 1 GiB para o Gradle e no máximo dois workers, com tarefas sem paralelismo entre projetos.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

O Wrapper usa a distribuição Gradle 8.9 e a armazena em cache. Para reaproveitar diretamente o Gradle 8.9 já instalado, execute `& C:\Android\Gradle\gradle-8.9\bin\gradle.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`.

Os testes de JVM validam a entrada de configuração do Telegram. No Samsung, conclua **Configurar permissões** e use os dois testes no painel. Depois, bloqueie o aparelho, digite o PIN incorreto uma vez e verifique o alerta, a posição e a foto na conversa com o bot.
