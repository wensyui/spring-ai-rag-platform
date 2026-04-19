package com.itheima.ai.tools;

import com.itheima.ai.entity.po.Course;
import com.itheima.ai.entity.po.School;
import com.itheima.ai.entity.query.CourseQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

@SpringBootTest
class CoursesToolsTest {
    @Autowired
    private CoursesTools coursesTools;

    @Test
    void queryCourses() {
        CourseQuery courseQuery = new CourseQuery();
        courseQuery.setEdu(4);
        List<Course> courses = coursesTools.queryCourses(courseQuery);
        courses.forEach(System.out::println);
    }

    @Test
    void querySchools() {
        List<School> schools = coursesTools.querySchools();
        schools.forEach(System.out::println);
    }

    @Test
    void saveCourseReservation() {
        Integer id =  coursesTools.saveCourseReservation("JavaEE","昌平校区","wensiy","15322224444","");
        System.out.println(id);
    }
}