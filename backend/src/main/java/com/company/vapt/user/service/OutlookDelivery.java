package com.company.vapt.user.service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name="vapt.mail.enabled",havingValue="true")
public class OutlookDelivery {
    @Bean
    public static ThreadPoolTaskScheduler noticeScheduler(){
        var scheduler=new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("report-notice-");
        return scheduler;
    }

    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectMapper mapper;
    private final String tenant,client,secret,sender;
    private String token;
    private long validUntil;

    public OutlookDelivery(ObjectMapper mapper,@Value("${vapt.mail.tenant}") String tenant,
            @Value("${vapt.mail.client}") String client,@Value("${vapt.mail.secret}") String secret,
            @Value("${vapt.mail.sender}") String sender){
        if(!tenant.matches("[a-zA-Z0-9.-]+")||client.isBlank()||secret.isBlank()||sender.isBlank())
            throw new IllegalArgumentException("Configure Outlook tenant, sender and application credentials");
        this.mapper=mapper;this.tenant=tenant;this.client=client;this.secret=secret;this.sender=sender;
    }
    private static String encode(String s){return URLEncoder.encode(s,StandardCharsets.UTF_8);}

    void send(String email,String subject,String body) throws IOException,InterruptedException {
        if(token==null||System.currentTimeMillis()>=validUntil){
            String form="grant_type=client_credentials&scope="+encode("https://graph.microsoft.com/.default")
                    +"&client_id="+encode(client)+"&client_secret="+encode(secret);
            var auth=HttpRequest.newBuilder(URI.create("https://login.microsoftonline.com/"+tenant+"/oauth2/v2.0/token"))
                    .timeout(Duration.ofSeconds(15)).header("Content-Type","application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build();
            var response=http.send(auth,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200) throw new IOException("Token request declined");
            var data=mapper.readTree(response.body());
            token=data.path("access_token").asString("");
            if(token.isBlank()) throw new IOException("Missing token");
            validUntil=System.currentTimeMillis()+Math.max(0,data.path("expires_in").asInt(0)-90)*1000L;
        }
        var message=Map.of("subject",subject,"body",Map.of("contentType","Text","content",body),
                "toRecipients",List.of(Map.of("emailAddress",Map.of("address",email))));
        var request=HttpRequest.newBuilder(URI.create("https://graph.microsoft.com/v1.0/users/"+encode(sender)+"/sendMail"))
                .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+token)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(Map.of("message",message)))).build();
        var response=http.send(request,HttpResponse.BodyHandlers.discarding());
        if(response.statusCode()==401) token=null;
        if(response.statusCode()!=202) throw new IOException("Mail request declined");
    }
}
