package com.example.darksoulsstylepatch.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * 配置文件统一 UTF-8 读写。
 *
 * 为什么需要：{@code FileReader} / {@code FileWriter} 使用**操作系统默认编码**
 * （中文 Windows = GBK，英文 Windows = CP1252），导致两个问题：
 *   1. 同一份配置在不同语言的系统上互相读不了；
 *   2. 非中文系统写中文字体名/图片名会变成 "?"。
 *
 * 统一为 UTF-8 之后，所有系统行为一致。
 */
public final class TextFileIo {

    private TextFileIo() {}

    /** 以 UTF-8 打开文本文件用于读取。 */
    public static Reader reader(File file) throws IOException {
        return new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
    }

    /** 以 UTF-8 打开文本文件用于写入（会覆盖）。 */
    public static Writer writer(File file) throws IOException {
        return new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
    }
}
