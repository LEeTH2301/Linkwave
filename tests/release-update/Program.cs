using System.IO.Compression;
using System.Net;
using System.Diagnostics;
using System.Security.Cryptography;
using System.Text.Json;
using Linkwave;

if(args is ["--old-test-player"] || args is ["--finish-update",_,_]){
    string path=Environment.GetEnvironmentVariable("LINKWAVE_TEST_RESTART")!;
    var updater=new ReleaseUpdater(Path.Combine(path,"Updates"),Path.Combine(path,"original"),new(1,2,2));
    if(args[0]=="--old-test-player"){
        if(!updater.Ready)throw new Exception("Missing package before restart");
        ReleaseUpdater.StartRestartHelper();
        await Task.Delay(300);
        File.WriteAllText(Path.Combine(path,"saved-before-exit"),"OK");
    }else{
        if(!ReleaseUpdater.WaitForPrevious(args) || !File.Exists(Path.Combine(path,"saved-before-exit")) || !updater.LaunchNewer())
            throw new Exception("Restart did not wait for the old player or launch the update");
    }
    return;
}
// The staged fixture is a real, versioned apphost that acknowledges a successful launch.
if(Path.GetFileName(Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory))=="1.2.3"){
    var bucket=Directory.GetParent(Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory))!;
    new ReleaseUpdater(bucket.Parent!.FullName,Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory),new(1,2,3)).ConfirmStartup();
    return;
}
var temp=Directory.CreateTempSubdirectory("linkwave-release-test-");
try{
    var root=Path.Combine(temp.FullName,"Updates");
    var pack=temp.CreateSubdirectory("pack");
    foreach(var name in new[]{"Linkwave.exe","Linkwave.dll","Linkwave.deps.json","Linkwave.runtimeconfig.json"})
        File.Copy(Path.Combine(AppContext.BaseDirectory,name),Path.Combine(pack.FullName,name));
    File.WriteAllText(Path.Combine(pack.CreateSubdirectory("ui").FullName,"index.html"),"test");
    var zip=Path.Combine(temp.FullName,"fixture.zip");
    ZipFile.CreateFromDirectory(pack.FullName,zip);
    var fake=new ReleaseServer(File.ReadAllBytes(zip));
    using var http=new HttpClient(fake);
    var old=new ReleaseUpdater(root,temp.CreateSubdirectory("original").FullName,new(1,2,2),http);
    var current=new ReleaseUpdater(root,temp.FullName,new(1,2,3),http);
    if((await current.Prepare(false,default)).ready || fake.Downloads!=0)throw new Exception("Downloaded an equal release");
    fake.Corrupt=true;
    try{await old.Prepare(false,default);throw new Exception("Accepted damaged ZIP");}catch(IOException){}
    if(Directory.GetFiles(root,"ready.txt",SearchOption.AllDirectories).Length!=0 || old.LaunchNewer())throw new Exception("Activated damaged ZIP");
    fake.Corrupt=false;
    await Task.WhenAll(old.Prepare(false,default),old.Prepare(true,default));
    if(fake.Downloads!=2)throw new Exception("Duplicate download");
    var ready=Directory.GetFiles(root,"ready.txt",SearchOption.AllDirectories).Single();
    var bucket=Path.GetDirectoryName(ready)!;
    File.Move(ready,Path.Combine(bucket,"trial.txt"));
    if((await old.Prepare(false,default)).ready || old.LaunchNewer())throw new Exception("Did not fall back after an unsuccessful launch");
    if(!(await old.Prepare(true,default)).ready)throw new Exception("Manual retry not prepared");
    var start=new ProcessStartInfo(Path.Combine(AppContext.BaseDirectory,"Linkwave.exe")){UseShellExecute=false};
    start.ArgumentList.Add("--old-test-player");start.Environment["LINKWAVE_TEST_RESTART"]=temp.FullName;
    using var prior=Process.Start(start)??throw new Exception("Could not start test player");
    await prior.WaitForExitAsync();if(prior.ExitCode!=0)throw new Exception("Old player failed");
    for(int i=0;i<100 && !File.Exists(Path.Combine(bucket,"active.txt"));i++)await Task.Delay(50);
    if(File.ReadAllText(Path.Combine(bucket,"active.txt"))!="1.2.3")throw new Exception("Updated app did not confirm its first launch");
    Console.WriteLine("Release check, hash rejection, single download, failed-start fallback, automatic exit, restart and new-version acknowledgement passed.");
}finally{
    for(int i=0;;i++){
        try{temp.Delete(true);break;}catch(IOException) when(i<20){await Task.Delay(50);}
        catch(UnauthorizedAccessException) when(i<20){await Task.Delay(50);}
    }
}

sealed class ReleaseServer(byte[] zip):HttpMessageHandler
{
    public bool Corrupt;
    public int Downloads;
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken token){
        const string name="Linkwave-Windows-x64.zip";
        const string url="https://github.com/LEeTH2301/Linkwave/releases/download/v1.2.3/"+name;
        if(request.RequestUri?.AbsoluteUri==url){
            Downloads++;
            var bytes=zip.ToArray();if(Corrupt)bytes[0]^=1;
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK){Content=new ByteArrayContent(bytes)});
        }
        if(request.RequestUri?.AbsoluteUri!="https://api.github.com/repos/LEeTH2301/Linkwave/releases/latest")throw new Exception("Unexpected repository");
        var meta=new {tag_name="v1.2.3",draft=false,prerelease=false,assets=new[]{new {name,browser_download_url=url,size=zip.Length,digest="sha256:"+Convert.ToHexString(SHA256.HashData(zip))}}};
        return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK){Content=new StringContent(JsonSerializer.Serialize(meta))});
    }
}
