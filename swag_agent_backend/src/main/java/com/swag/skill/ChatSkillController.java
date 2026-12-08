package com.swag.skill;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 登录后的聊天技能目录，供输入框中的 @ 菜单读取。 */
@RestController
@RequestMapping("/skills")
public class ChatSkillController {

    private final SkillAssembler assembler;

    public ChatSkillController(SkillAssembler assembler) {
        this.assembler = assembler;
    }

    @GetMapping(value = "/available", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<SkillAssembler.SkillSummary> available() {
        return assembler.availableSkills();
    }
}
