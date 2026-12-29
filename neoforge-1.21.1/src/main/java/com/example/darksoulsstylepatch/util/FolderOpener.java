package com.example.darksoulsstylepatch.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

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

    private static boolean activateExistingExplorerWindow(String folderPath) {
        String normalizedPath = folderPath.replace("\\", "/").toLowerCase();

        try {
            String psScript =
                "$shell = New-Object -ComObject Shell.Application; " +
                "$windows = $shell.Windows(); " +
                "foreach ($win in $windows) { " +
                "    $url = $win.LocationURL; " +
                "    if ($url -ne $null) { " +
                "        $path = $url.Replace('file:///', '').Replace('/', '\\').Replace('%20', ' '); " +
                "        $path = [System.Uri]::UnescapeDataString($path); " +
                "        if ($path.ToLower() -eq '" + normalizedPath + "') { " +
                "            $win.Visible = $true; " +
                "            return $true; " +
                "        } " +
                "    } " +
                "}; " +
                "return $false";

            ProcessBuilder pb = new ProcessBuilder("powershell", "-Command", psScript);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String output = reader.readLine();
            reader.close();
            process.waitFor();

            return "True".equalsIgnoreCase(output);
        } catch (Exception e) {
            return false;
        }
    }
}
