package com.itheima.ai.service;

import com.itheima.ai.entity.po.School;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

@SpringBootTest
class ISchoolServiceTest {
    @Autowired
    private ISchoolService schoolService;
    @Test
    void testGetSchools() {
        List<School> schools = schoolService.list();
        schools.forEach(System.out::println);
    }

}