package com.fyorin.sapconnector.core.connection

import com.fyorin.sapconnector.core.company.CompanyRegistry
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * A local in-memory implementation of the SessionPool. In a fully scaled multi-node environment,
 * this might be backed by Redis.
 */
@Service
class LocalSessionPool(private val companyRegistry: CompanyRegistry) : SessionPool {
    private val logger = LoggerFactory.getLogger(javaClass)

    private val sessionPools = ConcurrentHashMap<String, MutableList<B1Session>>()

    override fun acquireSession(companyDB: String): B1Session {
        val config =
                companyRegistry.getConfigForDb(companyDB)
                        ?: throw IllegalArgumentException(
                                "Company $companyDB not found in registry"
                        )

        val pool = sessionPools.computeIfAbsent(companyDB) { mutableListOf() }

        synchronized(pool) {
            // Find an available session
            val availableSession = pool.firstOrNull { !it.isBusy }

            if (availableSession != null) {
                // Check if it needs V3.0 aggressive recycling
                if (availableSession.needsRecycling(
                                config.sessionRecycleRequests,
                                config.sessionRecycleHours
                        )
                ) {
                    recycleSession(availableSession)
                    // The recycled session is replaced in the pool, get the new one
                    val newSession = pool.first { !it.isBusy }
                    newSession.isBusy = true
                    newSession.requestCount++
                    return newSession
                }

                availableSession.isBusy = true
                availableSession.requestCount++
                return availableSession
            }

            // No available session. Check if we can create a new one.
            if (pool.size < config.sessionPoolSize) {
                // Mocking the raw SAP login to avoid circular DI with B1Client in POC
                logger.info("Logging into SAP B1 Service Layer for $companyDB...")
                val newSession =
                        B1Session(
                                b1SessionId = "mock-session-\${System.currentTimeMillis()}",
                                routeId = "mock-route-\${companyDB}",
                                companyDB = companyDB,
                                createdAt = Instant.now()
                        )

                newSession.isBusy = true
                newSession.requestCount++
                pool.add(newSession)
                return newSession
            }

            // Pool is full and all sessions are busy.
            // In a real implementation we would block/wait here or throw an exception.
            throw IllegalStateException("Session pool exhausted for company $companyDB")
        }
    }

    override fun releaseSession(session: B1Session) {
        val pool = sessionPools[session.companyDB] ?: return
        synchronized(pool) { session.isBusy = false }
    }

    override fun invalidateSession(session: B1Session) {
        val pool = sessionPools[session.companyDB] ?: return
        synchronized(pool) { pool.remove(session) }
    }

    override fun recycleSession(session: B1Session) {
        val pool = sessionPools[session.companyDB] ?: return
        synchronized(pool) {
            // 1. Remove the old session
            pool.remove(session)

            // 2. Ideally, hit the SAP B1 Logout endpoint here to free HANA memory immediately:
            // b1ClientRaw.post(session.companyDB, "/Logout", emptyMap(), session)

            // 3. Create a new session
            logger.info("Recycling session for $session.companyDB. Acquiring fresh token...")
            val newSession =
                    B1Session(
                            b1SessionId = "mock-recycled-\${System.currentTimeMillis()}",
                            routeId = "mock-route-\${session.companyDB}",
                            companyDB = session.companyDB,
                            createdAt = Instant.now()
                    )
            pool.add(newSession)
        }
    }
}
