using System; using System.IO;
// 偽のスマホ。FA_CASE で振る舞いを変え、設定は FA_DIR のファイルに持つ
class P {
  static string D = Environment.GetEnvironmentVariable("FA_DIR"), C = Environment.GetEnvironmentVariable("FA_CASE");
  static string G(string k, string d) { var f = Path.Combine(D, k); return File.Exists(f) ? File.ReadAllText(f) : d; }
  static void S(string k, string v) { File.WriteAllText(Path.Combine(D, k), v); }
  static int N(string k) { int n = int.Parse(G(k, "0")) + 1; S(k, n.ToString()); return n; }
  static void Main(string[] a) {
    string s = string.Join(" ", a);
    File.AppendAllText(Path.Combine(D, "calls"), s + "\n");
    if (s == "devices") { Console.WriteLine("List of devices attached\nABC\tdevice\n"); return; }
    if (s.Contains("query-activities")) { bool ok = C != "old" || N("q") > 2; Console.WriteLine(ok ? "jp.himmel.silentcamera/.MainActivity" : "com.android.camera/.Camera"); return; }
    if (s.Contains("WAKEUP")) { if (C == "secoff" && N("w") < 3) Console.Error.WriteLine("java.lang.SecurityException: INJECT_EVENTS"); return; }
    if (s.Contains("settings get system double_click")) { Console.WriteLine(G("dc", "launch_camera")); return; }
    if (s.Contains("settings get secure camera_double")) { Console.WriteLine(G("cd", "null")); return; }
    if (s.Contains("settings put system double_click_power_key ")) { var v = s.Substring(s.IndexOf("power_key ") + 10).Split(';')[0].Trim(); S("dc", v); if (s.Contains("disabled 0")) S("cd", "0"); return; }
    if (s.Contains("settings delete secure camera_double")) { S("cd", "null"); return; }
    if (s.Contains("KEYCODE_HOME")) { S("top", "com.miui.home/.launcher"); return; }
    if (s.Contains("KEYCODE_POWER; ")) {
      if (C == "ng" || G("dc", "") != "none") return;
      S("top", C == "pick" && G("picked", "") == "" ? "com.android.intentresolver/.ResolverActivity" : "jp.himmel.silentcamera/.MainActivity"); return; }
    if (s.Contains("topResumedActivity")) { var t = G("top", "x"); if (t.Contains("Resolver") && N("t") > 3) { S("picked", "1"); S("top", "jp.himmel.silentcamera/.MainActivity"); } Console.WriteLine("topResumedActivity=ActivityRecord{" + t + "}"); return; }
  }
}
