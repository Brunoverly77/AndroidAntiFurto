using System;
using System.Collections.Generic;
using System.Diagnostics.Eventing.Reader;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Text;
using System.Threading.Tasks;
using System.Xml.Linq;
using Windows.Devices.Geolocation;
using Windows.Foundation;
using Windows.Media.Capture;
using Windows.Media.MediaProperties;
using Windows.Storage;

internal static class WindowsOperation
{
    private static async Task WaitAsync(IAsyncInfo operation)
    {
        var deadline = DateTime.UtcNow.AddSeconds(65);
        while (operation.Status == AsyncStatus.Started) {
            if (DateTime.UtcNow >= deadline) {
                operation.Cancel();
                throw new TimeoutException("O Windows não respondeu a tempo.");
            }
            await Task.Delay(100);
        }
    }

    internal static async Task<T> AsTask<T>(this IAsyncOperation<T> operation)
    {
        await WaitAsync(operation);
        return operation.GetResults();
    }

    internal static async Task AsTask(this IAsyncAction operation)
    {
        await WaitAsync(operation);
        operation.GetResults();
    }
}

internal sealed class Bot
{
    internal static readonly string DirectoryPath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AndroidAntiFurtoWindows");
    private static readonly string ConfigPath = Path.Combine(DirectoryPath, "telegram.xml");
    private static readonly XNamespace Namespace = "http://schemas.microsoft.com/powershell/2004/04";
    internal string Chat;
    internal string Token;

    internal static Bot Load()
    {
        if (!File.Exists(ConfigPath)) return null;
        var settings = XDocument.Load(ConfigPath);
        var encoded = settings.Descendants(Namespace + "SS").Single(e => (string)e.Attribute("N") == "Token").Value;
        var bytes = Enumerable.Range(0, encoded.Length / 2)
            .Select(i => Convert.ToByte(encoded.Substring(i * 2, 2), 16)).ToArray();
        return new Bot {
            Chat = settings.Descendants(Namespace + "S").Single(e => (string)e.Attribute("N") == "Chat").Value,
            Token = Encoding.Unicode.GetString(ProtectedData.Unprotect(bytes, null, DataProtectionScope.CurrentUser))
        };
    }

    internal void Save()
    {
        if (!System.Text.RegularExpressions.Regex.IsMatch(Chat, @"\A-?[1-9][0-9]{0,15}\z"))
            throw new InvalidOperationException("Confira o ID numérico do chat.");
        if (!System.Text.RegularExpressions.Regex.IsMatch(Token, @"\A[0-9]{1,20}:[A-Za-z0-9_-]{20,128}\z"))
            throw new InvalidOperationException("Confira o token do bot.");
        var encoded = BitConverter.ToString(ProtectedData.Protect(Encoding.Unicode.GetBytes(Token), null, DataProtectionScope.CurrentUser)).Replace("-", "");
        Directory.CreateDirectory(DirectoryPath);
        var previous = File.Exists(ConfigPath);
        var temporary = Path.Combine(DirectoryPath, Guid.NewGuid().ToString("N") + ".xml");
        try {
            new XElement(Namespace + "Objs", new XAttribute("Version", "1.1.0.1"),
                new XElement(Namespace + "Obj", new XAttribute("RefId", 0),
                    new XElement(Namespace + "MS",
                        new XElement(Namespace + "S", new XAttribute("N", "Chat"), Chat),
                        new XElement(Namespace + "SS", new XAttribute("N", "Token"), encoded)))).Save(temporary);
            if (previous) File.Replace(temporary, ConfigPath, null);
            else File.Move(temporary, ConfigPath);
        }
        finally { File.Delete(temporary); }
    }

    private async Task SendAsync(string method, HttpContent content)
    {
        var payload = Path.Combine(DirectoryPath, Guid.NewGuid().ToString("N") + ".tmp");
        using (content)
        {
            try {
                using (var output = File.Create(payload))
                    await content.CopyToAsync(output);
                var curl = new System.Diagnostics.ProcessStartInfo {
                    FileName = Path.Combine(Environment.SystemDirectory, "curl.exe"),
                    WorkingDirectory = Environment.SystemDirectory,
                    Arguments = "-q --config - --silent --max-time 15 --output NUL --write-out %{http_code}",
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    RedirectStandardInput = true,
                    RedirectStandardOutput = true
                };
                using (var process = System.Diagnostics.Process.Start(curl)) {
                    // Keep the token out of the process command line.
                    process.StandardInput.WriteLine("url = \"https://api.telegram.org/bot" + Token + "/" + method + "\"");
                    process.StandardInput.WriteLine("header = \"Content-Type: " +
                        content.Headers.ContentType.ToString().Replace("\"", "\\\"") + "\"");
                    process.StandardInput.WriteLine("data-binary = \"@" + payload.Replace("\\", "\\\\") + "\"");
                    process.StandardInput.Close();
                    var status = await process.StandardOutput.ReadToEndAsync();
                    process.WaitForExit();
                    if (process.ExitCode != 0)
                        throw new InvalidOperationException("Não foi possível conectar ao Telegram.");
                    if (status != "200")
                        throw new InvalidOperationException("O Telegram respondeu com o código " + status + ".");
                }
            }
            catch (IOException) { throw new InvalidOperationException("Falha ao preparar ou enviar os dados ao Telegram."); }
            catch (System.ComponentModel.Win32Exception) { throw new InvalidOperationException("O cliente de rede do Windows não está disponível."); }
            finally { File.Delete(payload); }
        }
    }

    private Task SendFieldsAsync(string method, string key, string value, params KeyValuePair<string, string>[] extra)
    {
        var fields = new List<KeyValuePair<string, string>> {
            new KeyValuePair<string, string>("chat_id", Chat),
            new KeyValuePair<string, string>(key, value)
        };
        fields.AddRange(extra);
        return SendAsync(method, new FormUrlEncodedContent(fields));
    }

    internal Task MessageAsync(string message) { return SendFieldsAsync("sendMessage", "text", message); }

    internal async Task<string> PhotoAsync(string label)
    {
        var folder = await StorageFolder.GetFolderFromPathAsync(DirectoryPath).AsTask();
        var file = await folder.CreateFileAsync(Guid.NewGuid().ToString("N") + ".jpg").AsTask();
        try {
            using (var camera = new MediaCapture()) {
                await camera.InitializeAsync(new MediaCaptureInitializationSettings { StreamingCaptureMode = StreamingCaptureMode.Video }).AsTask();
                await camera.CapturePhotoToStorageFileAsync(ImageEncodingProperties.CreateJpeg(), file).AsTask();
            }
            using (var form = new MultipartFormDataContent()) {
                form.Add(new StringContent(Chat), "chat_id");
                form.Add(new StringContent(label + " Webcam"), "caption");
                var photo = new StreamContent(File.OpenRead(file.Path));
                photo.Headers.ContentType = new System.Net.Http.Headers.MediaTypeHeaderValue("image/jpeg");
                form.Add(photo, "photo", "webcam.jpg");
                await SendAsync("sendPhoto", form);
            }
            return "Foto enviada.";
        }
        finally { File.Delete(file.Path); }
    }

    internal static async Task<BasicGeoposition> PositionAsync()
    {
        var position = await new Geolocator().GetGeopositionAsync(TimeSpan.FromMinutes(2), TimeSpan.FromSeconds(25)).AsTask();
        return position.Coordinate.Point.Position;
    }

    internal async Task<string> LocationAsync()
    {
        var position = await PositionAsync();
        await SendFieldsAsync("sendLocation", "latitude", position.Latitude.ToString(CultureInfo.InvariantCulture),
            new KeyValuePair<string, string>("longitude", position.Longitude.ToString(CultureInfo.InvariantCulture)));
        return "Localização enviada.";
    }

    internal async Task EvidenceAsync(string label, Action<string> report)
    {
        try { report(await PhotoAsync(label)); }
        catch (Exception e) { report("Foto indisponível. " + e.Message); }
        try { report(await LocationAsync()); }
        catch (Exception e) { report("Localização indisponível. " + e.Message); }
    }
}

internal static class Protection
{
    internal static string TaskName
    {
        get { return "AndroidAntiFurtoWindows-" + WindowsIdentity.GetCurrent().User.Value; }
    }

    private static dynamic Scheduler()
    {
        dynamic service = Activator.CreateInstance(Type.GetTypeFromProgID("Schedule.Service"));
        service.Connect();
        return service;
    }

    internal static int State()
    {
        dynamic task = FindTask(Scheduler().GetFolder("\\"));
        return task == null ? 0 : (int)task.State;
    }

    private static dynamic FindTask(dynamic folder)
    {
        try { return folder.GetTask(TaskName); }
        catch (Exception e) {
            // COM interop can translate these HRESULTs to IO exceptions.
            if (e.HResult == unchecked((int)0x80070002) || e.HResult == unchecked((int)0x80070003))
                return null;
            throw;
        }
    }

    internal static bool UsesCurrentExecutable()
    {
        dynamic action = Scheduler().GetFolder("\\").GetTask(TaskName).Definition.Actions.Item(1);
        return action.Arguments == "--monitorar" &&
            string.Equals((string)action.Path, InstalledMonitorPath(), StringComparison.OrdinalIgnoreCase);
    }

    private static string ExecutableHash(string path)
    {
        using (var stream = File.OpenRead(path))
        using (var sha = SHA256.Create())
            return BitConverter.ToString(sha.ComputeHash(stream)).Replace("-", "");
    }

    private static string InstalledMonitorPath()
    {
        var directory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "AndroidAntiFurto");
        var current = System.Windows.Forms.Application.ExecutablePath;
        return Path.Combine(directory, "Monitor-" + ExecutableHash(current) + ".exe");
    }

    private static string InstallMonitor()
    {
        var destination = InstalledMonitorPath();
        var directory = Path.GetDirectoryName(destination);
        Directory.CreateDirectory(directory);
        if ((File.GetAttributes(directory) & System.IO.FileAttributes.ReparsePoint) != 0)
            throw new IOException("A pasta de instalação é um redirecionamento.");

        var source = System.Windows.Forms.Application.ExecutablePath;
        if (!File.Exists(destination)) {
            var staging = Path.Combine(directory, Guid.NewGuid().ToString("N") + ".tmp");
            try {
                File.Copy(source, staging);
                File.Move(staging, destination);
            }
            finally { File.Delete(staging); }
        }
        if ((File.GetAttributes(destination) & System.IO.FileAttributes.ReparsePoint) != 0 ||
                ExecutableHash(source) != ExecutableHash(destination))
            throw new IOException("O monitor instalado não corresponde ao aplicativo.");
        return destination;
    }

    internal static void Enable()
    {
        dynamic service = Scheduler();
        dynamic folder = service.GetFolder("\\");
        if (Bot.Load() == null) throw new InvalidOperationException("Configure o bot primeiro.");
        var monitorPath = InstallMonitor();
        string user = WindowsIdentity.GetCurrent().Name;
        dynamic definition = service.NewTask(0);
        definition.Principal.UserId = user;
        definition.Principal.LogonType = 3; // Existing interactive session
        definition.Principal.RunLevel = 1;
        definition.Settings.ExecutionTimeLimit = "PT0S";
        definition.Settings.DisallowStartIfOnBatteries = false;
        definition.Settings.StopIfGoingOnBatteries = false;
        definition.Settings.MultipleInstances = 2;
        definition.Settings.RestartCount = 3;
        definition.Settings.RestartInterval = "PT1M";
        dynamic trigger = definition.Triggers.Create(9); // At logon
        trigger.UserId = user;
        dynamic action = definition.Actions.Create(0); // Execute
        action.Path = monitorPath;
        action.Arguments = "--monitorar";
        action.WorkingDirectory = Path.GetDirectoryName(monitorPath);
        dynamic existing = FindTask(folder);
        if (existing != null && (int)existing.State == 4) existing.Stop(0);
        dynamic task = folder.RegisterTaskDefinition(TaskName, definition, 6, user, null, 3, null);
        task.Run(null);
    }

    private static long LatestRecord()
    {
        var query = new EventLogQuery("Security", PathType.LogName) { ReverseDirection = true };
        using (var reader = new EventLogReader(query))
        using (var record = reader.ReadEvent())
            return record == null ? 0 : record.RecordId.GetValueOrDefault();
    }

    internal static async Task MonitorAsync()
    {
        long cursor = LatestRecord();
        var pending = new Queue<string>();
        while (true) {
            var bot = Bot.Load();
            if (bot == null) throw new InvalidOperationException("Bot não configurado.");
            long latest = LatestRecord();
            if (latest < cursor) cursor = 0;
            var query = new EventLogQuery("Security", PathType.LogName,
                "*[System[EventID=4625 and EventRecordID>" + cursor + " and EventRecordID<=" + latest +
                "] and EventData[Data[@Name='LogonType']='2' or Data[@Name='LogonType']='7' or Data[@Name='LogonType']='11' or Data[@Name='LogonType']='13']]");
            using (var reader = new EventLogReader(query)) {
                EventRecord record;
                while ((record = reader.ReadEvent()) != null) {
                    using (record) {
                        var label = "[ALERTA WINDOWS] " + record.TimeCreated.GetValueOrDefault().ToString("dd/MM/yyyy HH:mm:ss");
                        var text = label + " Falha de login ou desbloqueio em " + Environment.MachineName + ".";
                        try { await bot.MessageAsync(text); } catch { pending.Enqueue(text); }
                        var notes = new List<string>();
                        await bot.EvidenceAsync(label, notes.Add);
                        foreach (var note in notes.Where(n => n.Contains("indisponível"))) {
                            try { await bot.MessageAsync(label + " " + note); } catch (InvalidOperationException) { }
                        }
                    }
                }
            }
            cursor = latest;
            while (pending.Count > 0) {
                try { await bot.MessageAsync(pending.Peek()); pending.Dequeue(); }
                catch (InvalidOperationException) { break; }
            }
            await Task.Delay(5000);
        }
    }
}
