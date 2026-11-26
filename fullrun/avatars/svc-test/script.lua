-- Counts every Simple Voice Chat event this avatar gets and reports them through avatar:store,
-- where the fullrun driver reads them. Pings carry the voice level to the other client.
local hostMic, legacyMic, heard, pingsGot, level = 0, 0, 0, 0, 0

avatar:store("svc_loaded", client:isModLoaded("figurasvc"))
avatar:store("svc_api", svc ~= nil)

local function voiceLevel(pcm)
  local sum, n = 0, #pcm
  for i = 1, n do sum = sum + math.abs(pcm[i]) end
  return n > 0 and sum / n or 0
end

-- the local player's own voice, on the voice chat thread
function events.host_microphone(pcm)
  hostMic = hostMic + 1
  level = voiceLevel(pcm)
  avatar:store("host_mic", hostMic)
  avatar:store("host_level", level)
end

-- the old FiguraSVC event, also the own voice
events["svc.microphone"] = function(pcm)
  legacyMic = legacyMic + 1
  avatar:store("legacy_mic", legacyMic)
  avatar:store("svc_amplify", #svc:amplify(pcm, 2))
end

-- this avatar's player speaks, heard by whoever runs this copy of the avatar
function events.microphone(name, pcm)
  heard = heard + 1
  avatar:store("mic_heard", heard)
  avatar:store("mic_name", name)
  avatar:store("mic_level", voiceLevel(pcm))
end

function pings.voice(v)
  pingsGot = pingsGot + 1
  avatar:store("ping_count", pingsGot)
  avatar:store("ping_level", v)
end

function events.tick()
  if host:isHost() and world.getTime() % 20 == 0 then
    pings.voice(math.floor(level))
  end
end
