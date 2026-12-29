package com.noval.workbench.domain.repository;

import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;

import java.util.List;
import java.util.Optional;

/**
 * 分镜仓储接口
 */
public interface ShotRepository {
    List<Shot> findByNovelId(Long novelId);
    List<Shot> findByNovelIdPaged(Long novelId, int offset, int limit);
    int countByNovelId(Long novelId);
    Optional<Shot> findById(Long id);
    Shot save(Shot shot);
    void deleteById(Long id);
    void deleteByNovelId(Long novelId);

    /** 原子抢占推理任务：PENDING/FAILED -> INFERRING，并清空错误信息。返回受影响行数。 */
    int claimForInference(Long shotId);

    /** 原子抢占生图任务：INFERRED/FAILED 且 promptText 非空 -> GENERATING，并清空错误信息。 */
    int claimForGeneration(Long shotId);

    /** 推理完成：写回 promptText，INFERRING -> INFERRED。 */
    int completeInference(Long shotId, String promptText);

    /** 生图完成：写回主图/备选图，GENERATING -> GENERATED。 */
    int completeGeneration(Long shotId, String mainImageUrl, List<String> altImageUrls);

    /** 任务失败：仅当当前状态等于 fromState 时置为 FAILED 并写 errorMessage。 */
    int markFailed(Long shotId, ShotState fromState, String errorMessage);
}
