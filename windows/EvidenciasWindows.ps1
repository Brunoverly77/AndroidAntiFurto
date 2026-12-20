function Wait-WindowsOperation($Operation, [Type]$ResultType, [int]$TimeoutMs = 8000) {
    $extensions = [System.WindowsRuntimeSystemExtensions].GetMethods()
    if ($ResultType) {
        $method = $extensions | Where-Object {
            $_.Name -eq 'AsTask' -and $_.IsGenericMethodDefinition -and
            $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
        } | Select-Object -First 1
        $task = $method.MakeGenericMethod($ResultType).Invoke($null, @($Operation))
    } else {
        $method = $extensions | Where-Object {
            $_.Name -eq 'AsTask' -and !$_.IsGenericMethod -and
            $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.FullName -eq 'Windows.Foundation.IAsyncAction'
        } | Select-Object -First 1
        $task = $method.Invoke($null, @($Operation))
    }
    if (!$task.Wait($TimeoutMs)) { throw 'O Windows nao respondeu a tempo.' }
    if ($ResultType) { return $task.Result }
}

function Save-WindowsPhoto([string]$Path) {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $captureType = [Windows.Media.Capture.MediaCapture, Windows.Media.Capture, ContentType=WindowsRuntime]
    $folderType = [Windows.Storage.StorageFolder, Windows.Storage, ContentType=WindowsRuntime]
    $fileType = [Windows.Storage.StorageFile, Windows.Storage, ContentType=WindowsRuntime]
    $settings = [Windows.Media.Capture.MediaCaptureInitializationSettings, Windows.Media.Capture, ContentType=WindowsRuntime]::new()
    $settings.StreamingCaptureMode = [Windows.Media.Capture.StreamingCaptureMode, Windows.Media.Capture, ContentType=WindowsRuntime]::Video
    $camera = $captureType::new()
    try {
        Wait-WindowsOperation ($camera.InitializeAsync($settings))
        $folder = Wait-WindowsOperation ($folderType::GetFolderFromPathAsync([IO.Path]::GetDirectoryName($Path))) $folderType
        $file = Wait-WindowsOperation ($folder.CreateFileAsync([IO.Path]::GetFileName($Path))) $fileType
        $jpeg = [Windows.Media.MediaProperties.ImageEncodingProperties, Windows.Media.MediaProperties, ContentType=WindowsRuntime]::CreateJpeg()
        Wait-WindowsOperation ($camera.CapturePhotoToStorageFileAsync($jpeg, $file))
        return (Get-Item -LiteralPath $Path).Length -gt 0
    } finally {
        if ($camera -is [IDisposable]) { ([IDisposable]$camera).Dispose() }
    }
}

function Get-WindowsPosition {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $locator = [Windows.Devices.Geolocation.Geolocator, Windows.Devices.Geolocation, ContentType=WindowsRuntime]::new()
    $positionType = [Windows.Devices.Geolocation.Geoposition, Windows.Devices.Geolocation, ContentType=WindowsRuntime]
    $operation = $locator.GetGeopositionAsync([TimeSpan]::FromMinutes(2), [TimeSpan]::FromSeconds(25))
    $position = Wait-WindowsOperation $operation $positionType 28000
    return $position.Coordinate.Point.Position
}
