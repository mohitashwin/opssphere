package com.opssphere.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the lightweight Spring Scheduler used by the SLA monitor. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
