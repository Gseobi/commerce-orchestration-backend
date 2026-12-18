# 로컬 자원 관측

로컬 Compose의 PostgreSQL·Kafka와 애플리케이션을 시작한 후 JDK 21의 jcmd -l로 확인한
서비스 프로세스 번호를 PID로 지정한다. 도구가 없으면 해당 스냅샷은 생략한다.
Docker CLI가 있으면 default 컨텍스트에서 두 컨테이너가 실행 중이어야 한다.

```sh
python3 -B -m unittest discover -s scripts -p test_local_runtime_probe.py
python3 scripts/local_runtime_probe.py --port 8080 --workers 2 --count 100 --pid "$PID"
```

127.0.0.1의 health 경로만 조회하며 인증 정보, 쿼리, 응답 본문을 출력하지 않는다.
요청 전후의 힙 및 컨테이너 CPU·메모리·누적 I/O와 요청 지연을 비교한다.
실패도 지연 통계에 포함하며 HTTP 200 외 응답이나 시간 초과가 있으면 종료 코드 1이다.
짧은 표본과 두 시점의 스냅샷으로 처리 용량을 결정하지 않는다.

주문·정산 경로는 별도 합성 거래로 검증한다. 같은 부하에서 정산만 켠 경우와 웹훅 동시 활성화 시의
스케줄 시작 지연, DB 풀 대기, Kafka lag, GC 정지 시간과 메모리 회복을 비교한다.
운영 환경에서는 실행하지 않는다. 실행 중인 컨테이너와 이미지를 변경하지 않는다.
