package com.richard.fyoung.customerchannel.access.spi;

import com.richard.fyoung.customerchannel.access.model.ChannelImage;

/**
 * 延迟取图：平台只在消息里给一个凭证，真正下载放到管道的处理线程，不占用回调或长连接线程。
 * @author owlzhangfq@gmail.com
 */
@FunctionalInterface
public interface ChannelImageSource {

    /** 下载图片；取不到时抛出异常，由管道统一提示用户。 */
    ChannelImage load();
}
