package com.noval.workbench.application;

import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.ShotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 小说应用服务
 */
@Service
public class NovelService {

    private final NovelRepository novelRepository;
    private final ShotRepository shotRepository;

    public NovelService(NovelRepository novelRepository, ShotRepository shotRepository) {
        this.novelRepository = novelRepository;
        this.shotRepository = shotRepository;
    }

    public List<Novel> listAll() {
        return novelRepository.findAll();
    }

    public Optional<Novel> getById(Long id) {
        return novelRepository.findById(id);
    }

    public Novel create(Novel novel) {
        return novelRepository.save(novel);
    }

    public Novel update(Long id, Novel novel) {
        return novelRepository.save(Novel.builder()
                .id(id)
                .title(novel.getTitle())
                .content(novel.getContent())
                .source(novel.getSource())
                .vip(novel.isVip())
                .status(novel.getStatus())
                .build());
    }

    @Transactional
    public void delete(Long id) {
        // 先清除该小说下的全部分镜，再删除小说本身
        shotRepository.deleteByNovelId(id);
        novelRepository.deleteById(id);
    }
}
