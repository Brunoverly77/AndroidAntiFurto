using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading.Tasks;
using System.Windows.Forms;
using Windows.Devices.Geolocation;

internal sealed class Dashboard : Form
{
    private static readonly Color Background = Color.FromArgb(16, 21, 29);
    private static readonly Color Surface = Color.FromArgb(28, 37, 49);
    private static readonly Color Accent = Color.FromArgb(130, 232, 190);
    private static readonly Color Muted = Color.FromArgb(187, 201, 216);
    private readonly Panel panel = new Panel(), tests = new Panel();
    private readonly Panel content = new Panel();
    private readonly Button panelTab, testsTab, protectionButton, locationButton;
    private readonly Label monitorStatus, locationStatus, botStatus, feedback, testResult;
    private static readonly string LocationApproval = Path.Combine(Bot.DirectoryPath, "localizacao-autorizada");

    internal Dashboard()
    {
        Text = "AndroidAntiFurto para Windows";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        ClientSize = new Size(650, 635);
        MinimumSize = new Size(480, 425);
        AutoScroll = true;
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Background;
        ForeColor = Color.White;
        Font = new Font("Segoe UI", 10);
        content.Size = new Size(520, 625);
        Controls.Add(content);
        Resize += delegate { PositionContent(); };
        var shield = new PictureBox { SizeMode = PictureBoxSizeMode.Zoom, Image = Icon.ToBitmap() };
        Place(content, shield, 24, 22, 40, 40);
        var title = LabelAt(content, "AndroidAntiFurto", 76, 19, 420, 31, Accent);
        title.Font = new Font("Segoe UI", 20, FontStyle.Bold);
        LabelAt(content, "Proteção do Windows", 77, 52, 410, 22, Muted);
        panelTab = ButtonAt(content, "Painel", 24, 89, 230, delegate { ShowPage(true); });
        testsTab = ButtonAt(content, "Testes", 266, 89, 230, delegate { ShowPage(false); });
        Place(content, panel, 24, 143, 472, 470);
        Place(content, tests, 24, 143, 472, 470);

        var protection = Card(panel, "Proteção automática", 0, 130);
        monitorStatus = LabelAt(protection, "", 16, 43, 440, 24, Muted);
        protectionButton = ButtonAt(protection, "Ativar início automático", 16, 75, 440, async delegate { await ActivateProtection(); });
        var permission = Card(panel, "Permissões", 144, 108);
        locationStatus = LabelAt(permission, "", 16, 39, 440, 24, Muted);
        locationButton = ButtonAt(permission, "Autorizar localização", 16, 62, 440, async delegate { await AuthorizeLocation(); });
        RefreshLocationStatus();
        var telegram = Card(panel, "Telegram", 266, 126);
        botStatus = LabelAt(telegram, "", 16, 41, 440, 25, Muted);
        ButtonAt(telegram, "Configurar bot", 16, 72, 440, delegate { EditBot(); });
        feedback = LabelAt(panel, "", 0, 405, 472, 64, Muted);

        var message = Card(tests, "Mensagem de teste", 0, 108);
        var full = Card(tests, "Foto e localização", 122, 108);
        var result = Card(tests, "Resultado", 244, 200);
        testResult = LabelAt(result, "Os resultados aparecem aqui.", 16, 45, 440, 144, Muted);
        ButtonAt(message, "Enviar mensagem", 16, 53, 440, async delegate { await RunTest(false); });
        ButtonAt(full, "Enviar teste completo", 16, 53, 440, async delegate { await RunTest(true); });
        ShowPage(true);
        RefreshStatus();
        PositionContent();
    }

    private void PositionContent()
    {
        AutoScrollMinSize = new Size(content.Width, content.Height);
        content.Location = new Point(Math.Max(0, (ClientSize.Width - content.Width) / 2) + AutoScrollPosition.X,
            Math.Max(0, (ClientSize.Height - content.Height) / 4) + AutoScrollPosition.Y);
    }

    private void RefreshLocationStatus()
    {
        bool authorized = File.Exists(LocationApproval);
        try { if (new Geolocator().LocationStatus == PositionStatus.Disabled) authorized = false; }
        catch { }
        locationStatus.Text = authorized ? "Localização · Autorizada" : "Localização · Permissão pendente";
        locationStatus.ForeColor = authorized ? Accent : Muted;
        locationButton.Visible = !authorized;
    }

    private static void Place(Control parent, Control control, int x, int y, int width, int height)
    {
        control.SetBounds(x, y, width, height);
        parent.Controls.Add(control);
    }

    private static Label LabelAt(Control parent, string text, int x, int y, int width, int height, Color color)
    {
        var label = new Label { Text = text, ForeColor = color };
        Place(parent, label, x, y, width, height);
        return label;
    }

    private static Button ButtonAt(Control parent, string text, int x, int y, int width, EventHandler action)
    {
        var button = new Button { Text = text, FlatStyle = FlatStyle.Flat, BackColor = Accent, ForeColor = Background };
        button.FlatAppearance.BorderSize = 0;
        button.Click += action;
        Place(parent, button, x, y, width, 36);
        return button;
    }

    private static Panel Card(Control parent, string name, int y, int height)
    {
        var card = new Panel { BackColor = Surface };
        Place(parent, card, 0, y, 472, height);
        LabelAt(card, name, 16, 14, 440, 25, Accent);
        return card;
    }

    private void ShowPage(bool dashboard)
    {
        panel.Visible = dashboard;
        tests.Visible = !dashboard;
        panelTab.BackColor = dashboard ? Accent : Surface;
        panelTab.ForeColor = dashboard ? Background : Muted;
        testsTab.BackColor = dashboard ? Surface : Accent;
        testsTab.ForeColor = dashboard ? Muted : Background;
    }

    private void RefreshStatus()
    {
        try {
            int state = Protection.State();
            bool protectionEnabled = state > 1;
            monitorStatus.Text = state == 4 ? "Monitor em execução" :
                protectionEnabled ? "Início automático configurado" : "Início automático desativado";
            bool migrationNeeded = false;
            if (protectionEnabled) {
                try { migrationNeeded = !Protection.UsesCurrentExecutable(); }
                catch (System.Runtime.InteropServices.COMException) {
                    monitorStatus.Text += " · versão da tarefa não verificada";
                }
            }
            protectionButton.Visible = !protectionEnabled || migrationNeeded;
            protectionButton.Text = migrationNeeded ? "Atualizar início automático" : "Ativar início automático";
        }
        catch {
            monitorStatus.Text = "Estado do monitor indisponível";
            protectionButton.Visible = true;
            protectionButton.Text = "Configurar início automático";
        }
        try { botStatus.Text = Bot.Load() == null ? "Bot ainda não configurado" : "Dados do bot salvos"; }
        catch { botStatus.Text = "Abra Configurar bot para atualizar as credenciais."; }
    }

    private void EditBot()
    {
        Bot saved = null;
        try { saved = Bot.Load(); } catch { }
        using (var dialog = new Form { Text = "Configurar Telegram", ClientSize = new Size(440, 254),
            FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false,
            StartPosition = FormStartPosition.CenterParent, BackColor = Background, ForeColor = Color.White, Font = Font }) {
            LabelAt(dialog, "ID numérico do chat", 20, 20, 400, 24, Muted);
            LabelAt(dialog, "Token do bot", 20, 88, 400, 24, Muted);
            var chat = new TextBox { Text = saved == null ? "" : saved.Chat, BackColor = Surface, ForeColor = Color.White };
            var token = new TextBox { UseSystemPasswordChar = true, BackColor = Surface, ForeColor = Color.White };
            Place(dialog, chat, 20, 48, 400, 27);
            Place(dialog, token, 20, 116, 400, 27);
            var note = LabelAt(dialog, saved == null ? "" : "Deixe o token em branco para manter o atual.", 20, 151, 400, 42, Muted);
            dialog.AcceptButton = ButtonAt(dialog, "Salvar", 20, 199, 400, delegate {
                try {
                    new Bot { Chat = chat.Text.Trim(), Token = token.Text.Trim().Length == 0 && saved != null ?
                        saved.Token : token.Text.Trim() }.Save();
                    dialog.DialogResult = DialogResult.OK;
                }
                catch (Exception e) { note.Text = e.Message; }
            });
            if (dialog.ShowDialog(this) == DialogResult.OK) {
                feedback.Text = "Configuração salva nesta conta do Windows.";
                RefreshStatus();
            }
        }
    }

    private async Task ActivateProtection()
    {
        protectionButton.Enabled = false;
        try {
            using (var process = Process.Start(new ProcessStartInfo(Application.ExecutablePath, "--ativar") {
                Verb = "runas", UseShellExecute = true
            })) {
                await Task.Run(() => process.WaitForExit());
                feedback.Text = process.ExitCode == 0 ? "Início automático configurado." : "O Windows não conseguiu configurar o início automático.";
            }
        }
        catch { feedback.Text = "O Windows não autorizou a alteração da proteção."; }
        finally { protectionButton.Enabled = true; RefreshStatus(); }
    }

    private async Task AuthorizeLocation()
    {
        locationButton.Enabled = false;
        feedback.Text = "Aguardando autorização do Windows…";
        try {
            if (await Geolocator.RequestAccessAsync().AsTask() != GeolocationAccessStatus.Allowed) {
                if (File.Exists(LocationApproval)) File.Delete(LocationApproval);
                feedback.Text = "Permita a localização nas configurações de privacidade do Windows.";
                return;
            }
            Directory.CreateDirectory(Bot.DirectoryPath);
            File.WriteAllText(LocationApproval, "");
            await Bot.PositionAsync();
            feedback.Text = "O Windows forneceu uma localização recente.";
        }
        catch (Exception e) { feedback.Text = "Localização indisponível. " + e.Message; }
        finally { locationButton.Enabled = true; RefreshLocationStatus(); }
    }

    private async Task RunTest(bool full)
    {
        if (full && MessageBox.Show(this, "Enviar foto da webcam e localização deste PC ao Telegram?",
            "Teste completo", MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes)
            return;
        tests.Enabled = false;
        testResult.Text = "Enviando teste…";
        try {
            var bot = Bot.Load();
            if (bot == null) { testResult.Text = "Configure o Telegram na aba Painel."; return; }
            const string label = "[TESTE WINDOWS]";
            await bot.MessageAsync(label + " Aviso de teste de " + Environment.MachineName + ".");
            testResult.Text = "Mensagem enviada.";
            botStatus.Text = "Envio ao Telegram confirmado no teste";
            if (full) await bot.EvidenceAsync(label, note => testResult.Text += Environment.NewLine + note);
        }
        catch (Exception e) { testResult.Text = e.Message; }
        finally { tests.Enabled = true; }
    }
}

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        if (args.Length > 0 && args[0] == "--ativar") {
            try { Protection.Enable(); return 0; }
            catch (Exception e) { MessageBox.Show(e.Message, "AndroidAntiFurto"); return 1; }
        }
        if (args.Length > 0 && args[0] != "--monitorar") return 2;
        if (args.Length > 0 && args[0] == "--monitorar") {
            var status = 0;
            using (var timer = new Timer { Interval = 1 }) {
                timer.Tick += async delegate {
                    timer.Stop();
                    try { await Protection.MonitorAsync(); }
                    catch { status = 1; Application.ExitThread(); }
                };
                timer.Start();
                Application.Run();
            }
            return status;
        }
        Application.Run(new Dashboard());
        return 0;
    }
}
