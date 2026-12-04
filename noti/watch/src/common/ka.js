// 5.9 시험: 앱이 뒤로 가도 살아 있게 붙잡는 내려받기 (Vela '백그라운드 실행' — system.request 가 돌고 있으면 앱이 안 멈춤)
// 폰(Mi Manager 0.110)의 http://10.1.10.1/hold 가 아주 천천히(20초에 1바이트) 보내 주는 것을 받음
import request from '@system.request'

const st = { state: '시작 전', starts: 0, since: 0, last: '' }

function sec() { return Math.round((Date.now() - st.since) / 1000) + 's' }

function again(ms) { setTimeout(start, ms) }

function start() {
  if (st.starts >= 30) { st.state = '그만둠(30번)'; return }
  st.starts++
  st.since = Date.now()
  st.state = '요청'
  try {
    request.download({
      url: 'http://10.1.10.1/hold?n=' + st.starts,
      filename: 'rw6hold.bin',
      success(d) {
        st.state = '받는 중'
        try {
          request.onDownloadComplete({
            token: d.token,
            success() { st.last = '끝남 ' + sec(); st.state = '쉼'; again(30000) },
            fail(d2, code) { st.last = '끊김 ' + code + ' ' + sec(); st.state = '쉼'; again(30000) },
          })
        } catch (e) { st.state = '듣기 오류 ' + e.message }
      },
      fail(d, code) { st.last = '시작 실패 ' + code; st.state = '쉼'; again(60000) },
    })
  } catch (e) { st.state = '오류 ' + e.message }
}

function text() { return `${st.state}(${st.starts}번째${st.last ? ', 지난번 ' + st.last : ''})` }

export default { start, text }
