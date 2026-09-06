package com.moonbird.picturebackend.service;

import com.moonbird.picturebackend.manager.CosManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.*;

/** Durable, restart-safe deletion queue for objects no longer referenced by live pictures. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ObjectCleanupService {
    private final JdbcTemplate jdbc;
    private final CosManager cos;
    private final PlatformTransactionManager transactionManager;

    /** Enqueue in the caller transaction so rolled-back picture changes create no cleanup task. */
    public void enqueue(String reason,String... keys){
        for(String key:unique(keys))jdbc.update("""
                INSERT INTO core.object_cleanup_task(object_key,reason,status,next_attempt_at,lease_until,last_error,updated_at)
                VALUES(?,?,'PENDING',now(),NULL,NULL,now())
                ON CONFLICT(object_key) DO UPDATE SET reason=EXCLUDED.reason,
                  status=CASE WHEN object_cleanup_task.status IN ('DONE','RETAINED') THEN 'PENDING' ELSE object_cleanup_task.status END,
                  next_attempt_at=CASE WHEN object_cleanup_task.status IN ('DONE','RETAINED') THEN now() ELSE object_cleanup_task.next_attempt_at END,
                  lease_until=CASE WHEN object_cleanup_task.status IN ('DONE','RETAINED') THEN NULL ELSE object_cleanup_task.lease_until END,
                  last_error=CASE WHEN object_cleanup_task.status IN ('DONE','RETAINED') THEN NULL ELSE object_cleanup_task.last_error END,
                  updated_at=now()
                """,key,reason);
    }

    /** Upload already reached COS but its database transaction failed; persist compensation independently. */
    public void enqueueRequiresNew(String reason,Collection<String> keys){
        if(keys==null || keys.isEmpty())return;
        TransactionTemplate tx=new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(ignored->enqueue(reason,keys.toArray(String[]::new)));
    }

    public void processKeys(String... keys){
        for(String key:unique(keys)){
            Long id=claimKey(key);
            if(id!=null)process(id,key);
        }
    }

    @Scheduled(fixedDelayString="${app.object-cleanup.interval-ms:60000}",
            initialDelayString="${app.object-cleanup.initial-delay-ms:30000}")
    public void processDue(){
        for(Task task:claimDue(25))process(task.id(),task.key());
    }

    private Long claimKey(String key){
        List<Long> ids=jdbc.queryForList("""
                UPDATE core.object_cleanup_task SET status='PROCESSING',lease_until=now()+interval '1 minute',updated_at=now()
                WHERE object_key=? AND (status='PENDING' OR (status='PROCESSING' AND lease_until<=now()))
                RETURNING id
                """,Long.class,key);
        return ids.isEmpty()?null:ids.getFirst();
    }

    private List<Task> claimDue(int limit){
        TransactionTemplate tx=new TransactionTemplate(transactionManager);
        List<Task> result=tx.execute(status->jdbc.query("""
                WITH due AS (
                  SELECT id FROM core.object_cleanup_task
                  WHERE (status='PENDING' AND next_attempt_at<=now())
                     OR (status='PROCESSING' AND lease_until<=now())
                  ORDER BY next_attempt_at,id FOR UPDATE SKIP LOCKED LIMIT ?
                )
                UPDATE core.object_cleanup_task t SET status='PROCESSING',lease_until=now()+interval '1 minute',updated_at=now()
                FROM due WHERE t.id=due.id RETURNING t.id,t.object_key
                """,(rs,n)->new Task(rs.getLong(1),rs.getString(2)),limit));
        return result==null?List.of():result;
    }

    private void process(long id,String key){
        try{
            Long references=jdbc.queryForObject("""
                    SELECT COUNT(*) FROM core.picture WHERE deleted_at IS NULL
                    AND (object_key=? OR thumbnail_object_key=?)
                    """,Long.class,key,key);
            if(references!=null && references>0){
                finish(id,"RETAINED",null);
                return;
            }
            cos.deleteObject(key);
            finish(id,"DONE",null);
        }catch(RuntimeException failure){
            String error=failure.getClass().getSimpleName()+": "+Objects.toString(failure.getMessage(),"");
            jdbc.update("""
                    UPDATE core.object_cleanup_task SET status='PENDING',attempt_count=attempt_count+1,
                      next_attempt_at=now()+(LEAST(3600,POWER(2,LEAST(attempt_count,11))::int)*interval '1 second'),
                      lease_until=NULL,last_error=?,updated_at=now() WHERE id=?
                    """,error.substring(0,Math.min(error.length(),1000)),id);
            log.warn("COS cleanup deferred key={} taskId={}",key,id);
        }
    }

    private void finish(long id,String status,String error){
        jdbc.update("UPDATE core.object_cleanup_task SET status=?,lease_until=NULL,last_error=?,updated_at=now() WHERE id=?",status,error,id);
    }
    private Set<String> unique(String... keys){
        Set<String> result=new LinkedHashSet<>();
        if(keys!=null)for(String key:keys)if(key!=null && !key.isBlank())result.add(cos.normalizeKey(key));
        return result;
    }
    private record Task(long id,String key){}
}
