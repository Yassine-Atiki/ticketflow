package com.ticketflow.bookingservice;

import com.ticketflow.bookingservice.client.EventCatalogClient;
import com.ticketflow.bookingservice.client.EventCapacityClient;
import com.ticketflow.bookingservice.client.CustomerEligibilityClient;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableFeignClients(clients = {
        EventCatalogClient.class,
        EventCapacityClient.class,
        CustomerEligibilityClient.class
})
public class BookingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BookingServiceApplication.class, args);
    }
}