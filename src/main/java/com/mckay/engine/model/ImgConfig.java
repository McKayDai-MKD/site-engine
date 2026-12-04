package com.mckay.engine.model;

/**
 * 图片存储/处理配置（§18.2/18.4 D20/D21）：<code>&lt;picture-pic&gt;</code> 出图方式。
 * <ul>
 *   <li><b>local</b>（默认）：引擎本地 on-the-fly <code>/img/</code> 派生端点（Thumbnailator + WebP）。</li>
 *   <li><b>oss</b>：自有站走 OSS/S3 + CDN 时，图片处理直接交给 OSS（<code>x-oss-process</code>），
 *       引擎 <code>/img/</code> 省掉。由 site-config 的 imageStorage 开关控制。</li>
 * </ul>
 * <p>src 为 "oss" 时，<code>ossDomain</code> 是 OSS/CDN 基础域名（如 {@code https://img.example.com}），
 * <code>ossProcess</code> 是可选的自定义处理模板（含 {@code {w}}/{@code {f}} 占位符）；为空则用默认
 * {@code image/resize,w_{w}}（+ {@code /format,{f}} 当有格式转换）。
 */
public record ImgConfig(String storage, String ossDomain, String ossProcess) {

    /** 本地默认：走引擎 /img/ 派生，不启 OSS。 */
    public static ImgConfig local() {
        return new ImgConfig("local", null, null);
    }

    /** 是否启用 OSS 出图：storage=oss 且 ossDomain 非空。 */
    public boolean ossEnabled() {
        return "oss".equalsIgnoreCase(storage)
            && ossDomain != null && !ossDomain.isBlank();
    }
}