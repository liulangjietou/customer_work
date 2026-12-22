package com.richard.fyoung.customeradmin.openapi.service;

import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.openapi.dto.OpenChatRequest;
import com.richard.fyoung.customeradmin.workspace.chat.dto.ChatAttachmentDTO;
import com.richard.fyoung.customeradmin.workspace.chat.service.ChatAttachmentService;
import com.richard.fyoung.customerwork.data.attachment.AttachmentParseStatus;
import com.richard.fyoung.customerwork.data.attachment.VisionOcrParser;
import com.richard.fyoung.customerwork.safety.security.spotlight.ContentSpotlighter;
import com.richard.fyoung.customerwork.safety.security.spotlight.UntrustedSource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 渠道用户图片：识别并留存，再与用户的文字合成一条对话消息。
 *
 * <p>识别出的文字来自图片而不是用户亲手输入，一律放进隔离块，不能被当成指令。
 * 这里直接调用 {@link ContentSpotlighter}，不走前端拼接格式再按正则还原——
 * 识别结果里可能恰好有分隔线，会把后半段漏在隔离块外面。</p>
 * @author owlzhangfq@gmail.com
 */
@Service
public class OpenChannelImageService {

    private static final String NO_TEXT_FOUND =
        "（用户发来一张图片，但没有从中识别出文字。你看不到图片画面，请让用户用文字说明图片内容，不要猜测。）";

    private final ChatAttachmentService attachmentService;
    private final OpenChannelService channelService;

    public OpenChannelImageService(ChatAttachmentService attachmentService, OpenChannelService channelService) {
        this.attachmentService = attachmentService;
        this.channelService = channelService;
    }

    /** 调用方须先完成绑定与会话归属校验，否则任何持有令牌的人都能借此消耗识别额度。 */
    public ImageMessage accept(String agentCode, OpenChatRequest request, MultipartFile file) {
        if (!VisionOcrParser.isImage(StringUtils.getFilenameExtension(file.getOriginalFilename()))) {
            throw new BizException(ResultCode.PARAM_INVALID, "只支持图片文件");
        }
        ChatAttachmentDTO image = attachmentService.parseAttachment(file, request.channelType(), request.sessionId(),
            agentCode, channelService.channelSubjectId(
                request.channelType(), request.appKey(), request.externalUserId()));
        boolean recognized = AttachmentParseStatus.SUCCESS.name().equals(image.parseStatus())
            && StringUtils.hasText(image.content());
        String description = recognized
            ? ContentSpotlighter.wrap(UntrustedSource.USER_ATTACHMENT, "用户图片中识别出的文字：\n" + image.content())
            : NO_TEXT_FOUND;
        String text = request.message().isEmpty() ? description : request.message() + "\n\n" + description;
        return new ImageMessage(text, List.of(image.id()));
    }

    /** 合成后的消息正文与需要绑定到该消息的附件。 */
    public record ImageMessage(String text, List<String> attachmentIds) {
    }
}
