from pathlib import Path
root=Path(__file__).resolve().parents[1]/"app/src/main/java/app/linkdrop"
engine=(root/"Engine.java").read_text()
worker=(root/"LookupWorker.java").read_text()
service=(root/"TransferService.java").read_text()
for name,src in [("Engine",engine),("LookupWorker",worker),("TransferService",service)]:
    for obsolete in ["checkCooldown", "Engine.cooldown", "LD-COOLDOWN", "resumeQueue", "Waiting before retrying YouTube requests", "conservativeUntil"]:
        assert obsolete not in src, (name,obsolete)
assert "RequestGate.requiresUserRetry(reason)" in service
assert "Transfers.failQueuedForRateLimit(this)" in service
assert "attempt>=1" in service and "LD-NETWORK" in service
assert "Semaphore(2,true)" in engine
print("No fixed queue cooldown; bounded network retry and concurrency retained")
