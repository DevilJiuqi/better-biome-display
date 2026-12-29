package com.example.darksoulsstylepatch.config;

import com.example.darksoulsstylepatch.client.DspClientMod;
import com.example.darksoulsstylepatch.util.FolderOpener;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.*;
import java.security.MessageDigest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class PresetManager {
    
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    
    private static File getModBaseDir() {
        return new File(MinecraftClient.getInstance().runDirectory, "config/better-biome-display");
    }
    
    private static File getFontsDir() {
        return new File(getModBaseDir(), "fonts");
    }
    
    private static File getBackgroundsDir() {
        return new File(getModBaseDir(), "backgrounds");
    }
    
    private static File getSoundsDir() {
        return new File(getModBaseDir(), "sounds");
    }
    
    private static File getTempDir() {
        File tempDir = new File(getModBaseDir(), "temp");
        if (!tempDir.exists()) {
            tempDir.mkdirs();
        }
        return tempDir;
    }

    private static File getHashMapFile() {
        // 限制模式使用独立的导入去重记录（file_hashes_restrict.json）：
        // 与自由版预设互不影响，也无法通过去重记录互相探测对方导入过的文件
        if (ModConfig.isRestrictPresetsActive()) {
            return new File(getModBaseDir(), "file_hashes_restrict.json");
        }
        return new File(getModBaseDir(), "file_hashes.json");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, String>> loadHashMap() {
        File file = getHashMapFile();
        if (!file.exists()) {
            return new HashMap<>();
        }
        try (java.io.Reader reader = TextFileIo.reader(file)) {
            Object obj = GSON.fromJson(reader, new TypeToken<Map<String, Map<String, String>>>() {}.getType());
            if (obj instanceof Map) {
                return (Map<String, Map<String, String>>) obj;
            }
        } catch (Exception e) {
            System.err.println("[BBD] 读取文件哈希表失败：" + e.getMessage());
        }
        return new HashMap<>();
    }

    private static void saveHashMap(Map<String, Map<String, String>> hashMap) {
        try (java.io.Writer writer = TextFileIo.writer(getHashMapFile())) {
            GSON.toJson(hashMap, writer);
        } catch (Exception e) {
            System.err.println("[BBD] 保存文件哈希表失败：" + e.getMessage());
        }
    }

    private static String getFileHash(File file) {
        try (InputStream is = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 导入文件并进行哈希去重：内容相同的文件（无论文件名是否相同，如同一个文件被重命名过）
     * 只保留一份物理文件，以最先导入的为准；后续导入的文件改引用已保留的那份。
     * 返回最终使用的文件名（不含扩展名），返回 null 表示无需处理。
     */
    private static String dedupImportFile(File srcFile, File destDir, String type,
                                          Map<String, Map<String, String>> hashMap,
                                          String originalBaseName, String extension,
                                          String presetName, List<File> newFilesList) throws IOException {
        String hash = getFileHash(srcFile);
        if (hash.isEmpty()) {
            return originalBaseName;
        }

        Map<String, String> typeMap = hashMap.computeIfAbsent(type, k -> new HashMap<>());

        // 1. 已有同内容文件（先导入的保留），直接复用
        String existingBase = typeMap.get(hash);
        if (existingBase != null) {
            File existingFile = new File(destDir, existingBase + extension);
            if (existingFile.exists()) {
                return existingBase;
            }
            // 文件已丢失，移除记录后按新文件处理
            typeMap.remove(hash);
        }

        // 2. 目标文件处理
        String finalBaseName = originalBaseName;
        File destFile = new File(destDir, originalBaseName + extension);
        if (destFile.exists()) {
            // 同名且内容相同 → 直接复用已有文件
            if (hash.equals(getFileHash(destFile))) {
                typeMap.put(hash, originalBaseName);
                return originalBaseName;
            }
            // 同名但内容不同 → 改名避免覆盖（带预设名前缀，冲突追加序号）
            finalBaseName = originalBaseName + "_" + presetName;
            destFile = new File(destDir, finalBaseName + extension);
            int counter = 1;
            while (destFile.exists()) {
                if (hash.equals(getFileHash(destFile))) {
                    typeMap.put(hash, finalBaseName);
                    return finalBaseName;
                }
                finalBaseName = originalBaseName + "_" + presetName + (counter++);
                destFile = new File(destDir, finalBaseName + extension);
            }
        }

        // 3. 复制文件并记录哈希
        Files.copy(srcFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        typeMap.put(hash, finalBaseName);
        newFilesList.add(destFile);
        return finalBaseName;
    }
    
    public static boolean exportPreset(String presetName) {
        // 限制模式：禁止导出预设（预设可能引用本地文件，导出到其它环境后不可用）
        if (ModConfig.isRestrictPresetsActive()) {
            sendChatMessage("限制模式下无法导出预设");
            return false;
        }
        try {
            ModConfig.PresetData preset = ModConfig.presets.get(presetName);
            if (preset == null) {
                sendChatMessage("预设不存在：" + presetName);
                return false;
            }
            
            File zipFile = new File(ModConfig.PRESETS_DIR, presetName + ".zip");
            File tempDir = getTempDir();
            File presetTempDir = new File(tempDir, presetName);
            
            deleteDir(presetTempDir);
            presetTempDir.mkdirs();
            
            File presetJson = new File(presetTempDir, "preset.json");
            try (java.io.Writer writer = TextFileIo.writer(presetJson)) {
                GSON.toJson(preset, writer);
            }
            
            if (preset.usedFiles != null && preset.usedFiles.fonts != null) {
                if (preset.usedFiles.fonts.size() > MAX_PRESET_FILES_PER_TYPE) {
                    sendChatMessage("导出预设失败：字体文件超过 " + MAX_PRESET_FILES_PER_TYPE + " 个");
                    deleteDir(presetTempDir);
                    return false;
                }
                File fontsTempDir = new File(presetTempDir, "fonts");
                fontsTempDir.mkdirs();
                for (String fontName : preset.usedFiles.fonts) {
                    File fontFile = findFontFile(fontName);
                    if (fontFile != null && fontFile.exists()) {
                        if (!validateFontFile(fontFile)) {
                            sendChatMessage("导出预设失败：字体「" + fontFile.getName() + "」格式无效或超过大小上限");
                            deleteDir(presetTempDir);
                            return false;
                        }
                        Path sourcePath = fontFile.toPath();
                        Path destPath = new File(fontsTempDir, fontFile.getName()).toPath();
                        Files.copy(sourcePath, destPath, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            
            if (preset.usedFiles != null && preset.usedFiles.backgrounds != null) {
                if (preset.usedFiles.backgrounds.size() > MAX_PRESET_FILES_PER_TYPE) {
                    sendChatMessage("导出预设失败：背景图片超过 " + MAX_PRESET_FILES_PER_TYPE + " 个");
                    deleteDir(presetTempDir);
                    return false;
                }
                File backgroundsTempDir = new File(presetTempDir, "backgrounds");
                backgroundsTempDir.mkdirs();
                for (String bgName : preset.usedFiles.backgrounds) {
                    File bgFile = findBackgroundFile(bgName);
                    if (bgFile != null && bgFile.exists()) {
                        if (!validatePngFile(bgFile)) {
                            sendChatMessage("导出预设失败：背景图片「" + bgFile.getName() + "」格式无效或超过大小/分辨率上限");
                            deleteDir(presetTempDir);
                            return false;
                        }
                        Path sourcePath = bgFile.toPath();
                        Path destPath = new File(backgroundsTempDir, bgFile.getName()).toPath();
                        Files.copy(sourcePath, destPath, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            
            if (preset.usedFiles != null && preset.usedFiles.sounds != null) {
                if (preset.usedFiles.sounds.size() > MAX_PRESET_FILES_PER_TYPE) {
                    sendChatMessage("导出预设失败：音效文件超过 " + MAX_PRESET_FILES_PER_TYPE + " 个");
                    deleteDir(presetTempDir);
                    return false;
                }
                File soundsTempDir = new File(presetTempDir, "sounds");
                soundsTempDir.mkdirs();
                for (String soundName : preset.usedFiles.sounds) {
                    File soundFile = findSoundFile(soundName);
                    if (soundFile != null && soundFile.exists()) {
                        if (!validateOggFile(soundFile)) {
                            sendChatMessage("导出预设失败：音效「" + soundFile.getName() + "」格式无效或超过大小上限");
                            deleteDir(presetTempDir);
                            return false;
                        }
                        Path sourcePath = soundFile.toPath();
                        Path destPath = new File(soundsTempDir, soundFile.getName()).toPath();
                        Files.copy(sourcePath, destPath, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            
            createZip(presetTempDir, zipFile);
            deleteDir(presetTempDir);
            
            sendChatMessage("预设导出成功：" + presetName);
            openFolder(ModConfig.PRESETS_DIR);
            
            return true;
        } catch (Exception e) {
            System.err.println("[BBD] 导出预设失败：" + e.getMessage());
            e.printStackTrace();
            sendChatMessage("导出预设失败：" + e.getMessage());
            return false;
        }
    }
    
    public static int importPresets() {
        // 限制模式：禁止导入预设（导入的预设可能引用非服务器资源库文件）
        if (ModConfig.isRestrictPresetsActive()) {
            sendChatMessage("限制模式下无法导入预设");
            return 0;
        }
        int successCount = 0;
        int failCount = 0;
        int maxImport = 5;
        
        File[] zipFiles = ModConfig.PRESETS_DIR.listFiles((dir, name) -> name.toLowerCase().endsWith(".zip"));
        if (zipFiles == null || zipFiles.length == 0) {
            sendChatMessage("未检测到预设压缩包，请将 .zip 文件放入预设文件夹");
            openFolder(ModConfig.PRESETS_DIR);
            return 0;
        }
        
        if (zipFiles.length > maxImport) {
            sendChatMessage("检测到 " + zipFiles.length + " 个压缩包，最多导入 " + maxImport + " 个");
        }
        
        for (int i = 0; i < zipFiles.length && i < maxImport; i++) {
            File zipFile = zipFiles[i];
            if (importPresetFromZip(zipFile)) {
                successCount++;
                zipFile.delete();
            } else {
                failCount++;
            }
        }
        
        if (successCount > 0) {
            sendChatMessage("预设导入完成，成功：" + successCount + "，失败：" + failCount);
            ModConfig.loadPresets();
            // 导入预设后立即重新扫描维度并清理掉预设里携带的、
            // 但当前游戏不存在的维度（如其他 mod 的维度），避免污染参数切换表
            try {
                DspClientMod.forceRescanDimensions();
            } catch (Exception e) {
                System.err.println("[BBD] 导入后维度重新扫描失败：" + e.getMessage());
                e.printStackTrace();
            }
        }
        
        return successCount;
    }
    
    private static boolean importPresetFromZip(File zipFile) {
        String presetName = zipFile.getName().substring(0, zipFile.getName().lastIndexOf('.'));
        File tempDir = getTempDir();
        File presetTempDir = new File(tempDir, presetName);
        
        Map<File, File> backupMap = new HashMap<File, File>();
        List<File> newFilesList = new ArrayList<File>();
        Map<String, Map<String, String>> hashMap = loadHashMap();
        
        try {
            deleteDir(presetTempDir);
            unzip(zipFile, presetTempDir);
            
            File presetJsonFile = new File(presetTempDir, "preset.json");
            if (!presetJsonFile.exists()) {
                sendChatMessage("预设文件格式错误：缺少 preset.json");
                deleteDir(presetTempDir);
                return false;
            }
            
            ModConfig.PresetData preset;
            try (java.io.Reader reader = TextFileIo.reader(presetJsonFile)) {
                preset = GSON.fromJson(reader, ModConfig.PresetData.class);
            }
            
            if (preset == null) {
                sendChatMessage("预设文件解析失败：" + presetName);
                deleteDir(presetTempDir);
                return false;
            }
            
            File fontsTempDir = new File(presetTempDir, "fonts");
            if (fontsTempDir.exists()) {
                File fontsDestDir = getFontsDir();
                if (!fontsDestDir.exists()) {
                    fontsDestDir.mkdirs();
                }
                
                File[] fontFiles = fontsTempDir.listFiles();
                if (fontFiles != null) {
                    if (fontFiles.length > MAX_PRESET_FILES_PER_TYPE) {
                        sendChatMessage("预设包字体文件超过 " + MAX_PRESET_FILES_PER_TYPE + " 个，已拒绝导入：" + presetName);
                        deleteDir(presetTempDir);
                        return false;
                    }
                    for (File fontFile : fontFiles) {
                        if (!fontFile.isFile()) continue;
                        String originalName = fontFile.getName();
                        String baseName = originalName.substring(0, originalName.lastIndexOf('.'));
                        String extension = originalName.substring(originalName.lastIndexOf('.'));
                        
                        if (!validateFontFile(fontFile)) {
                            sendChatMessage("字体文件格式无效：" + originalName);
                            continue;
                        }
                        
                        String finalBaseName = dedupImportFile(fontFile, fontsDestDir, "fonts", hashMap,
                                baseName, extension, presetName, newFilesList);
                        if (finalBaseName != null && !finalBaseName.equals(baseName)) {
                            if (preset.usedFiles != null && preset.usedFiles.fonts != null) {
                                for (int i = 0; i < preset.usedFiles.fonts.size(); i++) {
                                    if (preset.usedFiles.fonts.get(i).equals(baseName)) {
                                        preset.usedFiles.fonts.set(i, finalBaseName);
                                    }
                                }
                            }
                            updateFontReferences(preset, baseName, finalBaseName);
                        }
                    }
                }
            }
            
            File backgroundsTempDir = new File(presetTempDir, "backgrounds");
            if (backgroundsTempDir.exists()) {
                File backgroundsDestDir = getBackgroundsDir();
                if (!backgroundsDestDir.exists()) {
                    backgroundsDestDir.mkdirs();
                }
                
                File[] bgFiles = backgroundsTempDir.listFiles();
                if (bgFiles != null) {
                    if (bgFiles.length > MAX_PRESET_FILES_PER_TYPE) {
                        sendChatMessage("预设包背景图片超过 " + MAX_PRESET_FILES_PER_TYPE + " 个，已拒绝导入：" + presetName);
                        deleteDir(presetTempDir);
                        return false;
                    }
                    for (File bgFile : bgFiles) {
                        if (!bgFile.isFile()) continue;
                        String originalName = bgFile.getName();
                        String baseName = originalName.substring(0, originalName.lastIndexOf('.'));
                        String extension = originalName.substring(originalName.lastIndexOf('.'));
                        
                        if (!validatePngFile(bgFile)) {
                            sendChatMessage("背景图片格式无效：" + originalName);
                            continue;
                        }
                        
                        String finalBaseName = dedupImportFile(bgFile, backgroundsDestDir, "backgrounds", hashMap,
                                baseName, extension, presetName, newFilesList);
                        if (finalBaseName != null && !finalBaseName.equals(baseName)) {
                            if (preset.usedFiles != null && preset.usedFiles.backgrounds != null) {
                                for (int i = 0; i < preset.usedFiles.backgrounds.size(); i++) {
                                    if (preset.usedFiles.backgrounds.get(i).equals(baseName)) {
                                        preset.usedFiles.backgrounds.set(i, finalBaseName);
                                    }
                                }
                            }
                            updateBackgroundReferences(preset, baseName, finalBaseName);
                        }
                    }
                }
            }
            
            File soundsTempDir = new File(presetTempDir, "sounds");
            if (soundsTempDir.exists()) {
                File soundsDestDir = getSoundsDir();
                if (!soundsDestDir.exists()) {
                    soundsDestDir.mkdirs();
                }
                
                File[] soundFiles = soundsTempDir.listFiles();
                if (soundFiles != null) {
                    if (soundFiles.length > MAX_PRESET_FILES_PER_TYPE) {
                        sendChatMessage("预设包音效文件超过 " + MAX_PRESET_FILES_PER_TYPE + " 个，已拒绝导入：" + presetName);
                        deleteDir(presetTempDir);
                        return false;
                    }
                    for (File soundFile : soundFiles) {
                        if (!soundFile.isFile()) continue;
                        String originalName = soundFile.getName();
                        String baseName = originalName.substring(0, originalName.lastIndexOf('.'));
                        String extension = originalName.substring(originalName.lastIndexOf('.'));
                        
                        if (!validateOggFile(soundFile)) {
                            sendChatMessage("音效文件格式无效：" + originalName);
                            continue;
                        }
                        
                        String finalBaseName = dedupImportFile(soundFile, soundsDestDir, "sounds", hashMap,
                                baseName, extension, presetName, newFilesList);
                        if (finalBaseName != null && !finalBaseName.equals(baseName)) {
                            if (preset.usedFiles != null && preset.usedFiles.sounds != null) {
                                for (int i = 0; i < preset.usedFiles.sounds.size(); i++) {
                                    if (preset.usedFiles.sounds.get(i).equals(baseName)) {
                                        preset.usedFiles.sounds.set(i, finalBaseName);
                                    }
                                }
                            }
                            updateSoundReferences(preset, baseName, finalBaseName);
                        }
                    }
                }
            }
            
            saveHashMap(hashMap);
            ModConfig.savePresetToFile(presetName, preset);
            ModConfig.loadPreset(presetName);
            
            deleteDir(presetTempDir);
            for (File backup : backupMap.values()) {
                backup.delete();
            }
            
            sendChatMessage("预设导入成功：" + presetName);
            return true;
            
        } catch (Exception e) {
            System.err.println("[BBD] 导入预设失败：" + presetName + " - " + e.getMessage());
            e.printStackTrace();
            
            try {
                for (Map.Entry<File, File> entry : backupMap.entrySet()) {
                    Path sourcePath = entry.getValue().toPath();
                    Path destPath = entry.getKey().toPath();
                    Files.copy(sourcePath, destPath, StandardCopyOption.REPLACE_EXISTING);
                }
                for (File newFile : newFilesList) {
                    newFile.delete();
                }
            } catch (Exception rollbackEx) {
                System.err.println("[BBD] 回滚失败：" + rollbackEx.getMessage());
            }
            
            deleteDir(presetTempDir);
            sendChatMessage("导入预设失败：" + presetName + " - " + e.getMessage());
            return false;
        }
    }
    
    private static File findFontFile(String fontName) {
        File fontsDir = getFontsDir();
        
        fontName = fontName.trim();
        if (fontName.toLowerCase().endsWith(".ttf")) {
            File file = new File(fontsDir, fontName);
            if (file.exists()) return file;
            fontName = fontName.substring(0, fontName.length() - 4);
        } else if (fontName.toLowerCase().endsWith(".otf")) {
            File file = new File(fontsDir, fontName);
            if (file.exists()) return file;
            fontName = fontName.substring(0, fontName.length() - 4);
        }
        
        File ttfFile = new File(fontsDir, fontName + ".ttf");
        if (ttfFile.exists()) {
            return ttfFile;
        }
        File otfFile = new File(fontsDir, fontName + ".otf");
        if (otfFile.exists()) {
            return otfFile;
        }
        return null;
    }
    
    private static File findBackgroundFile(String bgName) {
        File backgroundsDir = getBackgroundsDir();
        
        bgName = bgName.trim();
        if (bgName.toLowerCase().endsWith(".png")) {
            File file = new File(backgroundsDir, bgName);
            if (file.exists()) return file;
            bgName = bgName.substring(0, bgName.length() - 4);
        }
        
        return new File(backgroundsDir, bgName + ".png");
    }
    
    private static File findSoundFile(String soundName) {
        File soundsDir = getSoundsDir();
        
        soundName = soundName.trim();
        if (soundName.toLowerCase().endsWith(".ogg")) {
            File file = new File(soundsDir, soundName);
            if (file.exists()) return file;
            soundName = soundName.substring(0, soundName.length() - 4);
        }
        
        return new File(soundsDir, soundName + ".ogg");
    }
    
    /** 预设包/导出时每类资源最多文件数（防大量小文件占空间） */
    private static final int MAX_PRESET_FILES_PER_TYPE = 50;

    /** 字体：后缀 + 本地单文件上限（默认 20MB）+ 字体结构预校验（ResourceValidator） */
    private static boolean validateFontFile(File file) {
        if (file == null || !file.isFile()) return false;
        String name = file.getName().toLowerCase();
        if (!name.endsWith(".ttf") && !name.endsWith(".otf")) return false;
        return com.example.darksoulsstylepatch.config.ResourceValidator.isLocalFontUsable(file);
    }
    
    /** 图片：PNG 签名 + 服务器/上传硬上限 10MB 且像素 ≤ 4096×4096（只读头部不解码） */
    private static boolean validatePngFile(File file) {
        if (file == null || !file.isFile()) return false;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] header = new byte[8];
            if (fis.read(header) < 8) return false;
            if (!(header[0] == (byte) 0x89 && header[1] == 0x50
                    && header[2] == 0x4E && header[3] == 0x47)) return false;
        } catch (Exception e) {
            return false;
        }
        return com.example.darksoulsstylepatch.config.ResourceValidator.isImageUsable(file);
    }
    
    /** 音效：本地单文件上限（默认 20MB）+ Ogg 头校验（OggS + 版本 0） */
    private static boolean validateOggFile(File file) {
        if (file == null || !file.isFile()) return false;
        return com.example.darksoulsstylepatch.config.ResourceValidator.isLocalSoundUsable(file);
    }
    
    private static void updateBackgroundReferences(ModConfig.PresetData preset, String oldName, String newName) {
        if (preset.backgroundConfig == null) return;
        
        if (preset.backgroundConfig.biomeBackground != null && oldName.equals(preset.backgroundConfig.biomeBackground.selectedImage)) {
            preset.backgroundConfig.biomeBackground.selectedImage = newName;
        }
        if (preset.backgroundConfig.defaultDimensionBackground != null && oldName.equals(preset.backgroundConfig.defaultDimensionBackground.selectedImage)) {
            preset.backgroundConfig.defaultDimensionBackground.selectedImage = newName;
        }
        if (preset.backgroundConfig.customDimensionBackgrounds != null) {
            for (ModConfig.CustomDimensionBackground custom : preset.backgroundConfig.customDimensionBackgrounds) {
                if (custom.config != null && oldName.equals(custom.config.selectedImage)) {
                    custom.config.selectedImage = newName;
                }
            }
        }
    }
    
    private static void updateSoundReferences(ModConfig.PresetData preset, String oldName, String newName) {
        if (preset.soundConfig == null) return;
        
        if (preset.soundConfig.biomeSound != null && oldName.equals(preset.soundConfig.biomeSound.selectedSound)) {
            preset.soundConfig.biomeSound.selectedSound = newName;
        }
        if (preset.soundConfig.dimensionSound != null && oldName.equals(preset.soundConfig.dimensionSound.selectedSound)) {
            preset.soundConfig.dimensionSound.selectedSound = newName;
        }
        if (preset.soundConfig.customDimensionSounds != null) {
            for (ModConfig.CustomDimensionSound custom : preset.soundConfig.customDimensionSounds) {
                if (custom.config != null && oldName.equals(custom.config.selectedSound)) {
                    custom.config.selectedSound = newName;
                }
            }
        }
    }

    private static void updateFontReferences(ModConfig.PresetData preset, String oldName, String newName) {
        if (preset.fontConfig != null && oldName.equals(preset.fontConfig.selectedFont)) {
            preset.fontConfig.selectedFont = newName;
        }
        if (preset.biomeConfig != null && oldName.equals(preset.biomeConfig.selectedFont)) {
            preset.biomeConfig.selectedFont = newName;
        }
        if (preset.dimensionConfig != null && oldName.equals(preset.dimensionConfig.selectedFont)) {
            preset.dimensionConfig.selectedFont = newName;
        }
        if (preset.dimensionConfig != null && preset.dimensionConfig.customDimensionConfigs != null) {
            for (ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom : preset.dimensionConfig.customDimensionConfigs) {
                if (custom.config != null && oldName.equals(custom.config.selectedFont)) {
                    custom.config.selectedFont = newName;
                }
            }
        }
    }
    
    private static void createZip(File sourceDir, File zipFile) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
            addToZip(sourceDir, sourceDir, zos);
        }
    }
    
    private static void addToZip(File sourceDir, File currentDir, ZipOutputStream zos) throws IOException {
        File[] files = currentDir.listFiles();
        if (files == null) return;
        
        for (File file : files) {
            String entryName = currentDir.getAbsolutePath().substring(sourceDir.getAbsolutePath().length()) + "/" + file.getName();
            if (entryName.startsWith("/")) {
                entryName = entryName.substring(1);
            }
            
            if (file.isDirectory()) {
                addToZip(sourceDir, file, zos);
            } else {
                ZipEntry entry = new ZipEntry(entryName);
                zos.putNextEntry(entry);
                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] buffer = new byte[4096];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                    }
                }
                zos.closeEntry();
            }
        }
    }
    
    private static void unzip(File zipFile, File destDir) throws IOException {
        // 安全防护（预设包来自外部，可能被恶意构造）：
        //  1) ZipSlip：条目名含 ../ 或绝对路径时，会把文件写到 destDir 之外（等价于任意文件写入）
        //     → 规范化后必须落在 destDir 内，否则跳过该条目
        //  2) zip 炸弹：条目数 / 解压总量无上限会打满磁盘 → 设上限，超限中止本次导入
        final int maxEntries = 2000;
        final long maxTotalBytes = 512L * 1024 * 1024; // 512MB
        final String destRoot = destDir.getCanonicalPath();
        int entryCount = 0;
        long totalBytes = 0;

        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (++entryCount > maxEntries) {
                    throw new IOException("预设包条目过多（超过 " + maxEntries + " 个），已中止导入");
                }
                String entryName = entry.getName();
                if (entryName == null || entryName.isEmpty()) {
                    zis.closeEntry();
                    continue;
                }

                File destFile = new File(destDir, entryName);
                String destPath = destFile.getCanonicalPath();
                if (!destPath.equals(destRoot) && !destPath.startsWith(destRoot + File.separator)) {
                    System.err.println("[BBD] 预设包包含越界路径，已跳过：" + entryName);
                    zis.closeEntry();
                    continue;
                }

                if (entry.isDirectory()) {
                    destFile.mkdirs();
                } else {
                    if (destFile.getParentFile() != null && !destFile.getParentFile().exists()) {
                        destFile.getParentFile().mkdirs();
                    }
                    try (FileOutputStream fos = new FileOutputStream(destFile)) {
                        byte[] buffer = new byte[4096];
                        int bytesRead;
                        while ((bytesRead = zis.read(buffer)) != -1) {
                            totalBytes += bytesRead;
                            if (totalBytes > maxTotalBytes) {
                                throw new IOException("预设包解压总量超限（超过 "
                                        + (maxTotalBytes / 1024 / 1024) + "MB），已中止导入");
                            }
                            fos.write(buffer, 0, bytesRead);
                        }
                    }
                }
                zis.closeEntry();
            }
        }
    }
    
    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDir(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }
    
    private static void openFolder(File folder) {
        if (folder == null) {
            // 兜底也用"当前生效的预设目录"：限制模式下不会打开到常规（自由版）预设目录
            folder = ModConfig.getPresetsDir();
        }
        if (folder == null) return;
        FolderOpener.openFolder(folder);
    }
    
    private static void sendChatMessage(String message) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal(message), false);
        }
    }
}
