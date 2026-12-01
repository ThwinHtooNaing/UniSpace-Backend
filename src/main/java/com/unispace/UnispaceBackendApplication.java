package com.unispace;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class UnispaceBackendApplication {

    public static void main(String[] args) {
        if (args.length > 0 && "operator".equals(args[0])) {
            if (args.length != 1 || System.getenv("SPRING_DATASOURCE_URL") == null
                    || System.getenv("SPRING_DATASOURCE_URL").isBlank()) {
                throw new IllegalArgumentException("Operator execution requires an explicit deployment datasource");
            }
            SpringApplication.run(UnispaceBackendApplication.class, "--spring.main.web-application-type=none",
                    "--unispace.operator.enabled=true", "--spring.flyway.enabled=false", "--spring.sql.init.mode=never",
                    "--spring.jpa.hibernate.ddl-auto=none", "--unispace.push.enabled=false", "--unispace.uploads.enabled=false")
                    .close();
            return;
        }
        SpringApplication.run(UnispaceBackendApplication.class, args);
    }

}
