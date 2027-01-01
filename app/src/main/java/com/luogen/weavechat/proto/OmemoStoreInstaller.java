package com.luogen.weavechat.proto;

import org.jivesoftware.smackx.omemo.OmemoService;
import org.jivesoftware.smackx.omemo.signal.SignalFileBasedOmemoStore;

import java.io.File;

/** Java 侧安装文件型 OMEMO 存储，避开 Kotlin 对 OmemoService 九个泛型参数的捕获推断。 */
public final class OmemoStoreInstaller {
    private OmemoStoreInstaller() {}

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void install(File dir) {
        if (!dir.exists()) dir.mkdirs();
        OmemoService service = OmemoService.getInstance();
        service.setOmemoStoreBackend(new SignalFileBasedOmemoStore(dir));
    }
}
