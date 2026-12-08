package com.depository_manage.service.clck.impl;

import com.depository_manage.entity.clck.DailyCounter;
import com.depository_manage.mapper.clck.DailyCounterMapper;
import com.depository_manage.service.clck.DailyCounterService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
public class DailyCounterServiceImpl implements DailyCounterService {

    private final DailyCounterMapper dailyCounterMapper;

    public DailyCounterServiceImpl(DailyCounterMapper dailyCounterMapper) {
        this.dailyCounterMapper = dailyCounterMapper;
    }

    @Override
    public List<DailyCounter> findAll(Map<String, Object> params) {
        return dailyCounterMapper.findAll(params);
    }

    @Override
    public DailyCounter findById(Integer id) {
        return dailyCounterMapper.findById(id);
    }

    @Override
    public void insert(DailyCounter dailyCounter) {
        dailyCounterMapper.insert(dailyCounter);
    }

    @Override
    public void update(DailyCounter dailyCounter) {
        dailyCounterMapper.update(dailyCounter);
    }

    @Override
    public void deleteById(Integer id) {dailyCounterMapper.deleteById(id);}

    @Override
    @Transactional("clckTransactionManager")
    public Integer findAndUpdateCounterByDate(LocalDate date) {
        return reserveCounters(date, 1);
    }

    @Override
    @Transactional("clckTransactionManager")
    public int reserveCounters(LocalDate date, int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive");
        }
        // daily_counter.date is unique. The upsert locks the row until the transaction completes.
        dailyCounterMapper.incrementCounter(date, count);
        return dailyCounterMapper.findCounterByDate(date) - count + 1;
    }
}
