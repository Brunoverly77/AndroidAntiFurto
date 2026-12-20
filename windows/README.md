# Proteção do Windows

Para abrir o painel, clique duas vezes em `AndroidAntiFurtoWindows.cmd`. Configure o bot e consulte a autorização de localização na aba **Painel**. A aba **Testes** mostra o resultado dos envios. Se aparecer **Atualizar início automático**, clique para migrar a tarefa antiga para o executável. O Windows pede confirmação de administrador. Para recompilar, use `CompilarWindows.cmd`.

Este monitor usa o log Security do Windows para identificar falhas de login e desbloqueio locais registradas no evento 4625. Envia o nome do computador e o horário e tenta anexar uma foto da webcam e a localização fornecida pelo Windows.

Abra o Windows PowerShell na raiz do projeto e execute:

```powershell
.\windows\ProtecaoWindows.ps1 -Acao Configurar
.\windows\ProtecaoWindows.ps1 -Acao Testar
.\windows\ProtecaoWindows.ps1 -Acao TestarCompleto
```

Informe o token no prompt protegido e mantenha o mesmo usuário do Windows ao rodar os comandos. O arquivo de configuração salva o token protegido pelo Windows para essa conta. O mesmo bot e chat do Android podem ser usados, pois o monitor do PC apenas envia mensagens.

O teste completo pede confirmação antes de enviar. Habilite câmera para aplicativos da área de trabalho e os serviços de localização nas configurações de privacidade do Windows. O envio depende da webcam e da posição estarem disponíveis na sessão, inclusive quando a tela estiver bloqueada. O arquivo temporário da foto é removido após a tentativa de envio. O reenvio em memória se aplica ao aviso de texto.

Em um PowerShell aberto como administrador na mesma conta, execute:

```powershell
.\windows\ProtecaoWindows.ps1 -Acao Monitorar
```

Para iniciar automaticamente, encerre o monitor manual com Ctrl+C e rode uma vez no Windows PowerShell como administrador, usando a conta que configurou o bot.

```powershell
.\windows\ProtecaoWindows.ps1 -Acao AtivarInicioAutomatico
```

A tarefa inicia imediatamente e volta a iniciar ao entrar na conta do Windows após reiniciar. Ela pode continuar em execução com a sessão bloqueada. Para desativar e parar a tarefa, execute `-Acao DesativarInicioAutomatico` no mesmo script. Mantenha o projeto no mesmo caminho.

A auditoria de falhas de logon precisa estar ativa no Windows. Um PIN incorreto do Windows Hello só dispara o alerta se o sistema registrar um evento compatível. As tentativas são lidas a partir do início do monitoramento. Alertas de texto pendentes em memória são reenviados enquanto o monitor estiver rodando.

[Evento 4625 e tipos de logon](https://learn.microsoft.com/windows/security/threat-protection/auditing/event-4625)
