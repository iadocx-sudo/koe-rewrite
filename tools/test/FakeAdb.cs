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
    if (s.Contains("WAKEUP")) { if (C == "secoff" && N("w") < 3) Console.Error.WriteLine("java.lang.SecurityException: INJECT_EVENTS"); return; }
    if (s.Contains("versionCode=")) { Console.WriteLine("    versionCode=" + G("ver", C == "old" || C == "noinst" ? "6" : "8") + " minSdk=29"); return; }
    if (s.StartsWith("install")) { if (C != "noinst") S("ver", "8"); return; }
    if (s.Contains("settings get system double_click")) { Console.WriteLine(G("dc", "launch_camera")); return; }
    if (s.Contains("settings put system double_click_power_key ")) { S("dc", s.Substring(s.IndexOf("power_key ") + 10).Trim()); return; }
    if (s.Contains("settings get secure enabled_acc")) { Console.WriteLine(G("acc", "jp.himmel.claudebtn/.NavService:jp.himmel.siteblock/.BlockService")); return; }
    if (s.Contains("settings put secure enabled_acc")) { S("acc", s.Substring(s.IndexOf("services ") + 9).Split(';')[0].Trim()); return; }
    if (s.Contains("logcat -d -s")) {
      int n = N("lc"); bool on = G("dc", "") == "google_pay" && G("acc", "").Contains("PowerButton") && C != "nopress";
      int hits = !on ? 0 : n < 4 ? 0 : (G("slept", "") == "" ? 1 : (C == "nooff" ? 1 : N("lo") > 2 ? 2 : 1));
      Console.WriteLine("--------- beginning of main"); for (int k = 0; k < hits; k++) Console.WriteLine("I SilentCam: POWER x2 gap=180"); return; }
    if (s.Contains("KEYCODE_SLEEP")) { S("slept", "1"); return; }
    if (s.Contains("topResumedActivity")) { Console.WriteLine("topResumedActivity=ActivityRecord{jp.himmel.silentcamera/.MainActivity}"); return; }
  }
}
