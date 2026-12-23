// 試験用の偽adb。STATEフォルダのファイルで、入っている版と拒否回数を表す
using System; using System.IO;
class P { static int Main(string[] a) {
  string s = Environment.GetEnvironmentVariable("SB_STATE"), c = string.Join(" ", a);
  File.AppendAllText(Path.Combine(s, "calls.txt"), c + "\n");
  Func<string,int> get = k => { var f = Path.Combine(s, k); return File.Exists(f) ? int.Parse(File.ReadAllText(f)) : 0; };
  Action<string,int> set = (k, v) => File.WriteAllText(Path.Combine(s, k), v.ToString());
  if (c == "devices" && get("gone") > 0) { set("gone", get("gone") - 1); Console.WriteLine("List of devices attached\n"); return 0; }
  if (c == "devices") { Console.WriteLine("List of devices attached\nX123\tdevice\n"); return 0; }
  foreach (var p in new[] { "siteblock", "claudebtn" }) if (c.Contains("dumpsys package jp.himmel." + p)) {
    int v = get(p); if (v == 0) return 1; Console.WriteLine("    versionCode=" + v + " minSdk=28 targetSdk=34"); return 0; }
  if (c.Contains("KEYCODE_WAKEUP") && get("sec") == 1 && get("drop") > 0) { set("sec", 0); set("gone", get("drop")); Console.Error.WriteLine("adb.exe: no devices/emulators found"); return 1; }
  if (c.Contains("KEYCODE_WAKEUP") && get("sec") > 0) { set("sec", get("sec") - 1); Console.Error.WriteLine("java.lang.SecurityException: Injecting input events requires the caller to have the INJECT_EVENTS permission."); return 1; }
  if (c.StartsWith("install")) {
    int d = get("deny"); if (d > 0) { set("deny", d - 1); System.Threading.Thread.Sleep(get("slow") * 1000); Console.Error.WriteLine("Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]"); return 1; }
    set(c.Contains("site-block") ? "siteblock" : "claudebtn", c.Contains("site-block") ? 99 : 99); Console.WriteLine("Success"); return 0; }
  if (c.Contains("am start") && get("manual") == 1) { set(c.Contains("site-block") ? "siteblock" : "claudebtn", 99); return 0; }
  if (c.StartsWith("pull")) { Directory.CreateDirectory("result"); File.WriteAllBytes("result\\claude.png", Convert.FromBase64String("iVBORw0KGgoAAAANSUhEUgAAAAoAAAAUCAIAAAA7jDsBAAAAGElEQVR4XmP8z4APMOGVHZXGDkZDDSsAAJuPASd9qA7RAAAAAElFTkSuQmCC")); return 0; }
  if (c.Contains("siteblock_setup.sh") && c.StartsWith("shell sh")) Console.WriteLine("RESULT=OK");
  return 0; } }
