package com.example.darksoulsstylepatch.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class FolderOpener {

    private static final boolean IS_WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");
    private static final boolean IS_MAC = System.getProperty("os.name").toLowerCase().contains("mac");
    private static final boolean IS_LINUX = System.getProperty("os.name").toLowerCase().contains("linux");

    public static void openFolder(File folder) {
        if (folder == null) {
            return;
        }

        if (!folder.exists()) {
            folder.mkdirs();
        }

        String folderPath = folder.getAbsolutePath();

        if (IS_WINDOWS && activateExistingExplorerWindow(folderPath)) {
            return;
        }

        try {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                java.awt.Desktop.getDesktop().open(folder);
            } else if (IS_WINDOWS) {
                Runtime.getRuntime().exec("explorer.exe \"" + folderPath + "\"");
            } else if (IS_MAC) {
                Runtime.getRuntime().exec("open \"" + folderPath + "\"");
            } else if (IS_LINUX) {
                Runtime.getRuntime().exec("xdg-open \"" + folderPath + "\"");
            }
        } catch (Exception e) {
            System.err.println("[BBD] 打开文件夹失败：" + e.getMessage());
        }
    }

    /**
     * 若该路径已有打开的 Explorer 窗口：恢复（若最小化）并置顶，返回 true；
     * 无则返回 false，交由调用方新建窗口。
     * 脚本经 -EncodedCommand(UTF-16LE Base64) 传递，避免中文路径经命令行传参乱码导致永不命中。
     * 命中判定：窗口 LocationURL 解码后经 Path.GetFullPath 规范化，与目标路径规范化后不区分大小写比较。
     */
    private static boolean activateExistingExplorerWindow(String folderPath) {
        try {
            String target = folderPath.replace("'", "''");
            String ps =
                    "$target = '" + target + "'\n" +
                    "try { $target = [System.IO.Path]::GetFullPath($target) } catch {}\n" +
                    "$shell = New-Object -ComObject Shell.Application\n" +
                    "foreach ($win in $shell.Windows()) {\n" +
                    "    try { $url = $win.LocationURL } catch { continue }\n" +
                    "    if ($url -eq $null) { continue }\n" +
                    "    if (-not $url.StartsWith('file:///')) { continue }\n" +
                    "    $p = $url.Substring(8)\n" +
                    "    $p = [System.Uri]::UnescapeDataString($p).Replace('/','\\')\n" +
                    "    try { $p = [System.IO.Path]::GetFullPath($p) } catch { continue }\n" +
                    "    if ($p.ToLowerInvariant() -eq $target.ToLowerInvariant()) {\n" +
                    "        $win.Visible = $true\n" +
                    "        try {\n" +
                    "            Add-Type -TypeDefinition 'using System;using System.Runtime.InteropServices;public class W{[DllImport(\"user32.dll\")]public static extern bool SetForegroundWindow(IntPtr h);[DllImport(\"user32.dll\")]public static extern bool ShowWindow(IntPtr h,int c);}'\n" +
                    "            $hwnd = [System.IntPtr]$win.HWND\n" +
                    "            [W]::ShowWindow($hwnd, 9) | Out-Null\n" +
                    "            [W]::SetForegroundWindow($hwnd) | Out-Null\n" +
                    "        } catch {}\n" +
                    "        return $true\n" +
                    "    }\n" +
                    "}\n" +
                    "return $false\n";

            String encoded = Base64.getEncoder().encodeToString(ps.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-EncodedCommand", encoded);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            reader.close();
            process.waitFor();
            String output = sb.toString().trim();

            // 只要输出包含 true 即视为命中（避免 Add-Type 等额外输出混入导致精确比较失败后误走"新建"）
            return output.toLowerCase().contains("true");
        } catch (Exception e) {
            return false;
        }
    }
}
