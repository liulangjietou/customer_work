package com.richard.fyoung.customeradmin.aiconfig.channelrobot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.richard.fyoung.customeradmin.aiconfig.agent.entity.AiAgent;
import com.richard.fyoung.customeradmin.aiconfig.agent.mapper.AiAgentMapper;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.ChannelType;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.SessionMode;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.WeChatCallbackMode;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.dto.ChannelRobotSaveRequest;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.dto.ChannelRobotVO;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.entity.AiChannelRobot;
import com.richard.fyoung.customeradmin.aiconfig.channelrobot.mapper.AiChannelRobotMapper;
import com.richard.fyoung.customeradmin.common.crypto.AesGcmCryptoUtil;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customerwork.core.constant.ChannelTypes;
import com.richard.fyoung.customerwork.core.constant.StatusFlags;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Base64;

/**
 * 渠道机器人 CRUD：AppSecret 加密落库/留空不改、channelType 枚举校验、agentCode 必须绑定到启用的
 * 智能体（fast fail）。列表 VO 不回密文，仅回 {@code hasSecret} 布尔。
 *
 * <p>密码/密钥处理沿用 {@code WorkbenchSiteService} 手法（AES-GCM 密文入库，编辑留空复用原密文）。</p>
 * @author owlzhangfq@gmail.com
 */
@Service
public class ChannelRobotService {

    private final AiChannelRobotMapper robotMapper;
    private final AiAgentMapper agentMapper;
    private final AesGcmCryptoUtil cryptoUtil;

    public ChannelRobotService(AiChannelRobotMapper robotMapper, AiAgentMapper agentMapper,
                               AesGcmCryptoUtil cryptoUtil) {
        this.robotMapper = robotMapper;
        this.agentMapper = agentMapper;
        this.cryptoUtil = cryptoUtil;
    }

    /** 分页查询：channelType 精确筛选 + keyword 模糊匹配 robotName/appKey/agentCode，按创建时间倒序。 */
    public IPage<ChannelRobotVO> page(long current, long size, String channelType, String keyword) {
        LambdaQueryWrapper<AiChannelRobot> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(channelType)) {
            wrapper.eq(AiChannelRobot::getChannelType, channelType);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(AiChannelRobot::getRobotName, keyword)
                .or().like(AiChannelRobot::getAppKey, keyword)
                .or().like(AiChannelRobot::getAgentCode, keyword));
        }
        wrapper.orderByDesc(AiChannelRobot::getCreateTime);
        IPage<AiChannelRobot> page = robotMapper.selectPage(new Page<>(current, size), wrapper);
        return page.convert(this::toVo);
    }

    public void create(ChannelRobotSaveRequest request) {
        validateChannel(request);
        requireAgentEnabled(request.agentCode());
        requireAppKeyAvailable(request.channelType(), request.appKey(), null);
        if (!StringUtils.hasText(request.appSecret())) {
            throw new BizException(ResultCode.PARAM_MISSING, "appSecret 不能为空");
        }
        AiChannelRobot robot = new AiChannelRobot();
        fillFromRequest(robot, request);
        robot.setAppSecretCipher(cryptoUtil.encrypt(request.appSecret()));
        applyCallbackSecurity(robot, request, true);
        robotMapper.insert(robot);
    }

    public void update(Long id, ChannelRobotSaveRequest request) {
        AiChannelRobot robot = requireRobot(id);
        validateChannel(request);
        requireAgentEnabled(request.agentCode());
        requireAppKeyAvailable(request.channelType(), request.appKey(), id);
        fillFromRequest(robot, request);
        // appSecret 留空/null=不修改密文，沿用原密文，避免每次编辑都要重输
        if (StringUtils.hasText(request.appSecret())) {
            robot.setAppSecretCipher(cryptoUtil.encrypt(request.appSecret()));
        }
        applyCallbackSecurity(robot, request, false);
        robotMapper.updateById(robot);
    }

    public void delete(Long id) {
        requireRobot(id);
        robotMapper.deleteById(id);
    }

    /** 渠道类型必须可识别；企业微信的 AppKey 还要带上应用编号，格式不对时渠道侧起不来连接器。 */
    private void validateChannel(ChannelRobotSaveRequest request) {
        ChannelType type = ChannelType.fromCode(request.channelType());
        if (type == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "暂不支持的渠道类型: " + request.channelType());
        }
        if (type == ChannelType.WECOM && !request.appKey().matches(ChannelTypes.WECOM_APP_KEY_PATTERN)) {
            throw new BizException(ResultCode.PARAM_INVALID, "企业微信 AppKey 格式应为 CorpID:AgentId");
        }
    }

    /** agentCode 必须存在于 ai_agent 且启用，否则 fast fail。 */
    private void requireAgentEnabled(String agentCode) {
        AiAgent agent = agentMapper.selectOne(new LambdaQueryWrapper<AiAgent>()
            .eq(AiAgent::getAgentCode, agentCode));
        if (agent == null) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND, "绑定的智能体不存在: " + agentCode);
        }
        if (agent.getStatus() == null || agent.getStatus() != StatusFlags.ENABLED) {
            throw new BizException(ResultCode.AGENT_DISABLED, "绑定的智能体未启用: " + agentCode);
        }
    }

    /** (channelType, appKey) 唯一，冲突时给出友好错误（DB 唯一键的应用层前置校验）。 */
    private void requireAppKeyAvailable(String channelType, String appKey, Long excludeId) {
        LambdaQueryWrapper<AiChannelRobot> wrapper = new LambdaQueryWrapper<AiChannelRobot>()
            .eq(AiChannelRobot::getChannelType, channelType)
            .eq(AiChannelRobot::getAppKey, appKey);
        if (excludeId != null) {
            wrapper.ne(AiChannelRobot::getId, excludeId);
        }
        if (robotMapper.exists(wrapper)) {
            throw new BizException(ResultCode.RESOURCE_DUPLICATE, "同渠道下 appKey 已存在: " + appKey);
        }
    }

    private void fillFromRequest(AiChannelRobot robot, ChannelRobotSaveRequest request) {
        robot.setChannelType(request.channelType());
        robot.setRobotName(request.robotName());
        robot.setAppKey(request.appKey());
        robot.setRobotCode(request.robotCode());
        robot.setAgentCode(request.agentCode());
        robot.setSessionMode(resolveSessionMode(request.sessionMode()));
        robot.setRemark(request.remark());
        robot.setStatus(request.status() == null ? StatusFlags.ENABLED : request.status());
    }

    /** 微信安全模式密钥只在此处校验并加密，编辑留空沿用原密文。 */
    private void applyCallbackSecurity(AiChannelRobot robot, ChannelRobotSaveRequest request, boolean creating) {
        ChannelType type = ChannelType.fromCode(request.channelType());
        if (type == ChannelType.DINGTALK) {
            robot.setCallbackMode(WeChatCallbackMode.PLAINTEXT.getCode());
            robot.setEncodingAesKeyCipher(null);
            return;
        }
        if (!StringUtils.hasText(request.robotCode())) {
            throw new BizException(ResultCode.PARAM_MISSING, "回调 Token 不能为空");
        }
        // 企业微信回调只有加密一种形式，不看请求里的模式
        WeChatCallbackMode mode = type == ChannelType.WECOM
            ? WeChatCallbackMode.SAFE : resolveCallbackMode(request.callbackMode());
        robot.setCallbackMode(mode.getCode());
        if (mode == WeChatCallbackMode.PLAINTEXT) {
            robot.setEncodingAesKeyCipher(null);
            return;
        }
        if (StringUtils.hasText(request.encodingAesKey())) {
            validateEncodingAesKey(request.encodingAesKey());
            robot.setEncodingAesKeyCipher(cryptoUtil.encrypt(request.encodingAesKey()));
            return;
        }
        if (creating || !StringUtils.hasText(robot.getEncodingAesKeyCipher())) {
            throw new BizException(ResultCode.PARAM_MISSING, "安全模式 EncodingAESKey 不能为空");
        }
    }

    private WeChatCallbackMode resolveCallbackMode(String callbackMode) {
        if (!StringUtils.hasText(callbackMode)) {
            return WeChatCallbackMode.PLAINTEXT;
        }
        WeChatCallbackMode mode = WeChatCallbackMode.fromCode(callbackMode);
        if (mode == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "非法的微信回调模式: " + callbackMode);
        }
        return mode;
    }

    private void validateEncodingAesKey(String encodingAesKey) {
        if (encodingAesKey.length() != 43) {
            throw new BizException(ResultCode.PARAM_INVALID, "EncodingAESKey 必须为 43 位字符");
        }
        try {
            if (Base64.getDecoder().decode(encodingAesKey + "=").length != 32) {
                throw new BizException(ResultCode.PARAM_INVALID, "EncodingAESKey 格式非法");
            }
        } catch (IllegalArgumentException e) {
            throw new BizException(ResultCode.PARAM_INVALID, "EncodingAESKey 格式非法");
        }
    }

    /** 会话模式：空值取默认 continuous，非法值 fast fail。 */
    private String resolveSessionMode(String sessionMode) {
        if (!StringUtils.hasText(sessionMode)) {
            return SessionMode.CONTINUOUS.getCode();
        }
        SessionMode mode = SessionMode.fromCode(sessionMode);
        if (mode == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "非法的会话模式: " + sessionMode);
        }
        return mode.getCode();
    }

    private ChannelRobotVO toVo(AiChannelRobot robot) {
        ChannelRobotVO vo = new ChannelRobotVO();
        vo.setId(robot.getId());
        vo.setChannelType(robot.getChannelType());
        vo.setRobotName(robot.getRobotName());
        vo.setAppKey(robot.getAppKey());
        vo.setRobotCode(robot.getRobotCode());
        vo.setCallbackMode(StringUtils.hasText(robot.getCallbackMode())
            ? robot.getCallbackMode() : WeChatCallbackMode.PLAINTEXT.getCode());
        vo.setHasEncodingAesKey(StringUtils.hasText(robot.getEncodingAesKeyCipher()));
        vo.setAgentCode(robot.getAgentCode());
        vo.setSessionMode(robot.getSessionMode());
        vo.setStatus(robot.getStatus());
        vo.setRemark(robot.getRemark());
        vo.setHasSecret(StringUtils.hasText(robot.getAppSecretCipher()));
        vo.setCreateTime(robot.getCreateTime());
        vo.setUpdateTime(robot.getUpdateTime());
        return vo;
    }

    private AiChannelRobot requireRobot(Long id) {
        AiChannelRobot robot = robotMapper.selectById(id);
        if (robot == null) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND, "渠道机器人不存在: " + id);
        }
        return robot;
    }
}
