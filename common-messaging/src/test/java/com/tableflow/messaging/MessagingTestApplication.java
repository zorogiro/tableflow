package com.tableflow.messaging;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/**
 * The smallest application the library can run in. Nothing is scanned: each test imports the parts
 * it tests, as a service does.
 */
@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
public class MessagingTestApplication {}
