package com.moonbird.picturebackend.model.dto.picture;

import com.moonbird.picturebackend.model.vo.PictureResourceVO;

/**
 * `POST /api/v1/pictures` 的对外响应体（邀请制 Alpha 任务书 §3.1）。
 *
 * <p>{@code disposition} 只表达「本次请求是否新建了图片记录」这一事实，直接映射 core 已有的
 * {@code PictureService.UploadOutcome#created()}：</p>
 * <ul>
 *   <li>{@link #CREATED}：本次上传新建了记录；</li>
 *   <li>{@link #EXISTING}：命中同 owner 的哈希去重，返回该用户已有的活动图片，未创建第二条记录。</li>
 * </ul>
 *
 * <p>该结论不依赖第二次查重；调用方不得为判定 disposition 而重新查询重复记录。</p>
 */
public record PictureUploadResult(PictureResourceVO picture, String disposition) {

    public static final String CREATED = "CREATED";
    public static final String EXISTING = "EXISTING";

    public static PictureUploadResult of(PictureResourceVO picture, boolean created) {
        return new PictureUploadResult(picture, created ? CREATED : EXISTING);
    }
}
