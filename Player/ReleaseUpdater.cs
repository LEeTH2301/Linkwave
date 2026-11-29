using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net.Http;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Linkwave;

internal sealed class ReleaseUpdater
{
    internal record CheckResult(string message,bool ready=false);
    const string Repo="LEeTH2301/Linkwave", Asset="Linkwave-Windows-x64.zip";
    static readonly HttpClient Network=new(){Timeout=TimeSpan.FromMinutes(20)};
    internal static readonly Version Current=Version.Parse(typeof(ReleaseUpdater).Assembly.GetName().Version!.ToString(3));
    readonly string directory;
    readonly Version running;
    readonly HttpClient http;
    readonly SemaphoreSlim gate=new(1);
    internal ReleaseUpdater(string root,string installation,Version running,HttpClient? http=null){
        this.http=http??Network;this.running=running;
        var install=new DirectoryInfo(installation);
        // An installed update and the original shortcut share the same release directory.
        bool packaged=string.Equals(install.Parent?.Parent?.FullName,Path.GetFullPath(root),StringComparison.OrdinalIgnoreCase)
            && install.Parent!.Name.Length==64 && install.Parent.Name.All(Uri.IsHexDigit) && Parse(install.Name)!=null;
        var key=Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(install.FullName.TrimEnd(Path.DirectorySeparatorChar).ToUpperInvariant())));
        directory=packaged?install.Parent!.FullName:Path.Combine(root,key);
    }
    static Version? Parse(string? value)=>Version.TryParse(value,out var v) && v.Build>=0 && v.Revision<0 && v.ToString()==value?v:null;
    string Marker(string name)=>Path.Combine(directory,name+".txt");
    Version? Read(string name)=>File.Exists(Marker(name))?Parse(File.ReadAllText(Marker(name)).Trim()):null;
    internal bool Ready=>Read("ready") is {} version && version>running && ValidPackage(Path.Combine(directory,version.ToString()),version);
    internal static void StartRestartHelper(){
        using var self=Process.GetCurrentProcess();
        var info=new ProcessStartInfo(Path.Combine(AppContext.BaseDirectory,"Linkwave.exe")){
            WorkingDirectory=AppContext.BaseDirectory,UseShellExecute=false
        };
        info.ArgumentList.Add("--finish-update");
        info.ArgumentList.Add(self.Id.ToString(System.Globalization.CultureInfo.InvariantCulture));
        info.ArgumentList.Add(self.StartTime.ToUniversalTime().Ticks.ToString(System.Globalization.CultureInfo.InvariantCulture));
        using var child=Process.Start(info)??throw new IOException("업데이트 재시작을 준비할 수 없습니다.");
    }
    internal static bool WaitForPrevious(string[] args){
        if(args is not ["--finish-update",var pid,var ticks])return true;
        if(!int.TryParse(pid,out int id) || id<=0 || id==Environment.ProcessId || !long.TryParse(ticks,out long start))return false;
        try{
            using var previous=Process.GetProcessById(id);
            if(previous.StartTime.ToUniversalTime().Ticks!=start)return true;
            previous.WaitForExit();
        }catch(ArgumentException){}catch(InvalidOperationException){}
        return true;
    }
    void Mark(string name,Version value){
        string file=Marker(Guid.NewGuid().ToString("N"));
        try{File.WriteAllText(file,value.ToString());File.Move(file,Marker(name),true);}
        finally{File.Delete(file);}
    }
    bool ValidPackage(string folder,Version version){
        if(!new[]{"Linkwave.exe","Linkwave.dll","Linkwave.deps.json","Linkwave.runtimeconfig.json","ui/index.html"}.All(p=>File.Exists(Path.Combine(folder,p))))return false;
        return AssemblyName.GetAssemblyName(Path.Combine(folder,"Linkwave.dll")).Version?.ToString(3)==version.ToString();
    }
    internal void ConfirmStartup(){
        if(Read("trial")!=running)return;
        Mark("active",running);File.Delete(Marker("trial"));
        // Keep one prior package. Only retire directories created by this updater.
        var older=Directory.GetDirectories(directory).Select(path=>(path,v:Parse(Path.GetFileName(path))))
            .Where(p=>p.v!=null && p.v<running && File.Exists(Path.Combine(p.path,".linkwave-package")))
            .OrderByDescending(p=>p.v).Skip(1);
        foreach(var (path,_) in older){
                try{Directory.Delete(path,true);}catch(IOException){}catch(UnauthorizedAccessException){}
        }
    }
    internal bool LaunchNewer(Func<Process,bool>? started=null){
        Version? pending,active;
        try{pending=Read("ready");active=Read("active");}
        catch(Exception e) when(e is IOException or UnauthorizedAccessException){return false;}
        foreach(var version in new[]{pending,active}.OfType<Version>().Distinct()){
            if(version<=running)continue;
            var folder=Path.Combine(directory,version.ToString());
            try{
                if(!ValidPackage(folder,version))continue;
                if(version==pending){
                    File.Move(Marker("ready"),Marker("trial"),true);
                }
                var info=new ProcessStartInfo(Path.Combine(folder,"Linkwave.exe")){WorkingDirectory=folder,UseShellExecute=false};
                info.ArgumentList.Add("--start-release");
                using var next=Process.Start(info);
                if(next!=null && (started==null || started(next)))return true;
            }catch(Exception e) when(e is IOException or UnauthorizedAccessException or BadImageFormatException or System.ComponentModel.Win32Exception){Debug.WriteLine(e);}
        }
        return false;
    }
    async Task<HttpResponseMessage> Get(string url,CancellationToken token){
        using var request=new HttpRequestMessage(HttpMethod.Get,url);
        request.Headers.UserAgent.ParseAdd("Linkwave/"+running);
        var response=await http.SendAsync(request,HttpCompletionOption.ResponseHeadersRead,token).ConfigureAwait(false);
        try{return response.EnsureSuccessStatusCode();}
        catch{response.Dispose();throw;}
    }
    internal async Task<CheckResult> Prepare(bool manual,CancellationToken token){
        await gate.WaitAsync(token).ConfigureAwait(false);
        try{
            using var response=await Get("https://api.github.com/repos/"+Repo+"/releases/latest",token).ConfigureAwait(false);
            using var meta=JsonDocument.Parse(await response.Content.ReadAsStringAsync(token).ConfigureAwait(false));
            var release=meta.RootElement;
            var tag=release.GetProperty("tag_name").GetString();
            if(release.GetProperty("draft").GetBoolean() || release.GetProperty("prerelease").GetBoolean() ||
                tag?.StartsWith('v')!=true || Parse(tag[1..]) is not {} version)throw new IOException("정식 릴리스 버전을 확인할 수 없습니다.");
            if(version<=running)return new($"현재 v{running} · 새 업데이트가 없습니다.");
            if(!manual && Read("trial")==version && Read("active")!=version)return new($"v{version} 시작을 확인하지 못했습니다. 설정에서 다시 시도하세요.");
            var url=$"https://github.com/{Repo}/releases/download/{tag}/{Asset}";
            var asset=release.GetProperty("assets").EnumerateArray().FirstOrDefault(a=>a.GetProperty("name").GetString()==Asset);
            if(asset.ValueKind!=JsonValueKind.Object || asset.GetProperty("browser_download_url").GetString()!=url ||
                !asset.TryGetProperty("digest",out var digest) || digest.GetString() is not {Length:71} hash ||
                !hash.StartsWith("sha256:",StringComparison.Ordinal) || !hash[7..].All(Uri.IsHexDigit))
                throw new IOException("공식 ZIP의 SHA-256 확인값이 없습니다.");
            var size=asset.GetProperty("size").GetInt64();
            if(size<=0 || size>1024L*1024*1024)throw new IOException("업데이트 ZIP 크기가 올바르지 않습니다.");
            Directory.CreateDirectory(directory);
            var folder=Path.Combine(directory,version.ToString());
            if(!Directory.Exists(folder)){
                var stage=Directory.CreateDirectory(Path.Combine(directory,"stage-"+Guid.NewGuid().ToString("N")));
                try{
                    string zip=Path.Combine(stage.FullName,"release.zip");
                    using var fileResponse=await Get(url,token).ConfigureAwait(false);
                    await using(var stream=await fileResponse.Content.ReadAsStreamAsync(token).ConfigureAwait(false))
                    await using(var file=File.Create(zip)){
                        using var sha=IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
                        var buffer=new byte[128*1024];long received=0;int n;
                        while((n=await stream.ReadAsync(buffer,token).ConfigureAwait(false))>0){
                            received+=n;if(received>size)throw new IOException("업데이트 ZIP 크기가 일치하지 않습니다.");
                            sha.AppendData(buffer,0,n);await file.WriteAsync(buffer.AsMemory(0,n),token).ConfigureAwait(false);
                        }
                        if(received!=size || !Convert.ToHexString(sha.GetHashAndReset()).Equals(hash[7..],StringComparison.OrdinalIgnoreCase))
                            throw new IOException("업데이트 ZIP 무결성 검사에 실패했습니다.");
                    }
                    string files=Path.Combine(stage.FullName,"package");
                    ZipFile.ExtractToDirectory(zip,files);
                    token.ThrowIfCancellationRequested();
                    if(!ValidPackage(files,version))throw new IOException("ZIP의 실행 파일과 릴리스 버전이 일치하지 않습니다.");
                    File.WriteAllText(Path.Combine(files,".linkwave-package"),hash);
                    Directory.Move(files,folder);
                }finally{stage.Delete(true);}
            }
            if(!ValidPackage(folder,version) || !File.Exists(Path.Combine(folder,".linkwave-package")) ||
               !File.ReadAllText(Path.Combine(folder,".linkwave-package")).Equals(hash,StringComparison.OrdinalIgnoreCase))
                throw new IOException("준비된 업데이트 파일을 확인할 수 없습니다.");
            Mark("ready",version);
            return new($"v{version} 확인 완료 · 작업을 저장한 뒤 자동으로 재시작합니다.",true);
        }finally{gate.Release();}
    }
}
