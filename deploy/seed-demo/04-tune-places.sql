-- 실서버 장소 거르기·보상 차등(17단계). local 시드 db/seed-local/V904__tune_places.sql과 UPDATE 문이 같다.
-- 적용: psql -v ON_ERROR_STOP=1 -f 04-tune-places.sql (load-demo.sh는 01 다음에 돌린다). 장소 행을 지우거나 더하지 않아 장소 ID가 그대로다.
-- 생성: node scripts/tune-places.mjs --demo-seed ../deploy/deploy/seed-demo/03-activity.sql --sql-out src/main/resources/db/seed-local/V904__tune_places.sql --deploy-sql-out ../deploy/deploy/seed-demo/04-tune-places.sql (2026-12-09)
-- 입력: 시드 V900 33곳, V902 24곳, V903 3682곳(src/main/resources/db/seed-local)
-- 입력: 카카오 수집 원본 scripts/out/places-seoul.json(2026-12-03 20:58 수집, 후보 12075곳). 순번(rank)만 쓴다
-- 입력: 서울시 도서관 현황(작은도서관 포함) 1536건(서울 열린데이터광장 OA-15481, 파일 smalllib.json, 2026-12-09 정리)
-- 입력: 서울시 주요 공원 현황 133건(서울 열린데이터광장 OA-394, 파일 parks.json, 2026-12-09 정리)
-- 입력: 국가유산 목록(서울) 2331건(국가유산청 오픈API SearchKindOpenapiList.do, 파일 heritage_1.xml, heritage_2.xml, heritage_3.xml, heritage_4.xml, heritage_5.xml, 2026-12-09 정리)
-- 입력: 숨김 예외 scripts/tune-keep.json: 카페이마, 반쥴, 어니언 안국(한옥 카페), 차마시는뜰(한옥 찻집), 블루포트 중앙대학교점, 스노우플라워 중앙대본점, 카공족 중앙대정문점
-- 숨김(active=FALSE): 도서관 중 이름에 "작은도서관"이 있거나 공공데이터 종류가 작은도서관인 곳(80m), V903 안에서 CAFE 0.01도 칸마다 1곳, STUDY_CAFE 0.03도 칸마다 1곳만 남김(selectPerCell 순서). 숨김 예외 목록의 장소는 숨기지 않는다
-- 점수: 유적지가 국가유산과 맞으면(1000m) 국보·사적·사적및명승 500점+CURATED, 보물·시도 지정 400점. 주요 공원(500m) 200점+CURATED. 남은 스터디카페 100점
-- 주요 공원 이름을 견줄 때는 "근린"·"도시자연"도 뺀다(공공데이터 "여의도근린공원" = 카카오 "여의도공원")
-- 이름의 괄호 안에 "예정"이 있는 곳(아직 열지 않은 곳)은 숨긴다(모든 파일, 모든 분류. 칸 상한 계산에도 넣지 않는다). 이번에 5곳
-- 이름 맞추기: 괄호·"서울"·공백·가운뎃점을 빼고, 같거나 서로 포함하면 같은 곳. 후보가 여럿이면 정확히 같은 이름 먼저
-- 시드에서 이미 비활성인 곳 6곳(대형 프랜차이즈 카페)도 active = FALSE로 다시 적는다(원래 비활성 재확인). local 시드에서는 바뀌는 것이 없고, 시드를 그 전 상태로 넣은 DB에서는 그 장소가 숨는다
-- kakao_place_id 기준 UPDATE만 쓴다(장소 ID를 바꾸지 않는다). 두 번 돌려도 결과가 같다. 시드에만 있는 SAMPLE 행은 실서버에서 0행이 바뀐다
-- 이 파일은 생성 결과다. 손으로 고치지 말고 규칙이나 숨김 예외 목록을 바꿔 다시 만든다.

-- 원래 비활성 재확인(시드에서 이미 active=FALSE인 대형 프랜차이즈 카페. 시드를 그 전 상태로 넣은 DB에서도 숨긴다): 6곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '17148192'; -- 할리스 노량진역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '21855480'; -- 이디야커피 상도역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '432578365'; -- 스타벅스 상도역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1634362346'; -- 메가MGC커피 숭실대입구역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1746397370'; -- 스타벅스 중앙대점
UPDATE places SET active = FALSE WHERE kakao_place_id = 'SAMPLE-032'; -- 스타벅스 종로 일대 매장(샘플)

-- 작은도서관 숨김(이름에 "작은도서관"): 305곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '3360152'; -- 책마당SH작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '8159495'; -- 환원어린이작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '8382865'; -- 성메작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '8406780'; -- 신길6동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '8425625'; -- 송파1동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '9171437'; -- 대학동녹두작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '9706785'; -- 대림1동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '10870835'; -- 풍납1동바람드리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '11644478'; -- 은천동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '11897811'; -- 성현동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '12285834'; -- 대치1작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '14494842'; -- 통인어린이작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '15249939'; -- 성산글마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '17663974'; -- 즐거운가작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '17716506'; -- 당산1동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '19150518'; -- 용꿈꾸는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '19571036'; -- 와글와글작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '20992792'; -- 복사골작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21058070'; -- 해오름작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811808'; -- 개포4동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811813'; -- 도곡2동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811815'; -- 글익는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811817'; -- 함께크는우리 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811846'; -- 생각열매작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811847'; -- 채움작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811848'; -- 역마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811854'; -- 광명작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811855'; -- 도란도란쉼터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811857'; -- 도리샘작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811860'; -- 책마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811862'; -- 아리향기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811870'; -- 송정작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811871'; -- 글벗누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811879'; -- 자양2동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811882'; -- 자양4동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811906'; -- 오류2동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811909'; -- 고척2동주민센터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811911'; -- 해오름작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811913'; -- 맑은누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811915'; -- 꿈꾸는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811919'; -- 도란도란 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811928'; -- 수락작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811932'; -- 한울작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811938'; -- 책누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811942'; -- 반디작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811946'; -- 도란도란작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811953'; -- 쌍문1동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811954'; -- 쌍문2동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811960'; -- 창3동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811962'; -- 창5동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811967'; -- 창2동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811969'; -- 방학1동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811970'; -- 방학2동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811981'; -- 휘경2동 꿈빛누리 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812025'; -- 연희동아이누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812029'; -- 홍제1동새싹작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812031'; -- 홍제2동꿈이있는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812036'; -- 방배본동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812038'; -- 반포1동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812043'; -- 방배1동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812045'; -- 서초3동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812048'; -- 반포3동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812050'; -- 서초4동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812052'; -- 양재2동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812066'; -- 성수2가제1동어린이작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812102'; -- 잠실7동부렴마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812105'; -- 문정1동느티나무작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812109'; -- 잠실6동장미마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812157'; -- 영등포본동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812162'; -- 영등포동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812165'; -- 여의동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812239'; -- 새마을문고망우3동분회작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812253'; -- 새마을문고중화2동분회작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851109'; -- 내발산작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851118'; -- 삼성작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851123'; -- 인헌동보물섬작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851128'; -- 그림숲그림책작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851131'; -- 행운동마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851143'; -- 미성동책의향기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851144'; -- 보라매동다사랑작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851150'; -- 용신동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851153'; -- 장위1동새마을문고작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21851165'; -- 꿈꾸는평창동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '23815372'; -- 숲속작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '24527848'; -- 고맙습니다하난곡작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '25478245'; -- 상계숲속작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '25917720'; -- 고래이야기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26012328'; -- 청개구리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26076033'; -- 책이든거리 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26220004'; -- 장안벚꽃길작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26244867'; -- 언니네작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26297101'; -- 수명산작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26301035'; -- 창4동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26301053'; -- 창1동공립작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26304844'; -- 초안산숲속작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26316227'; -- 옹기종기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325264'; -- 지혜만들기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325274'; -- 꿈을이루는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325292'; -- 꿈자람책놀이터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325294'; -- 방배4동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26570981'; -- 용강동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26908620'; -- 해뜰작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27042356'; -- 참새작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27070668'; -- 씽크엘작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27119566'; -- 아름드리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27124014'; -- 고운달작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27404811'; -- 데시앙숲속작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '27529170'; -- 공감쉼터북카페형 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '31295159'; -- 독서당작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '32575489'; -- 고척벽산블루밍경로당 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '35192145'; -- 천왕마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '37024763'; -- 미소누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '37703756'; -- 카페함크작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '37759886'; -- 우남퍼스트빌작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '41261645'; -- 옥수동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '43634416'; -- 슈필라움작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '50649459'; -- 그루터기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '63841380'; -- 서빙고동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '68547781'; -- 서원마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '77913157'; -- 또바기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '77978772'; -- 허브작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '78976531'; -- 가좌행복작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '104883728'; -- 숲속별작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '111649311'; -- 삼육대평생교육원이야기방작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '112163377'; -- 북한산힐스테이트1차솔숲 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '117386762'; -- 이편한세상 송파파크센트럴 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '126686386'; -- 사람아이앤지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '136456688'; -- 문정2동숯내작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '174891190'; -- 목화마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '175416240'; -- 한양수자인사가정파크작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '178944741'; -- 구의1동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '181868127'; -- 다온북카페 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '197585381'; -- 덕수궁롯데캐슬아파트 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '202130428'; -- 방이1동조롱박작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '217599477'; -- 다빈작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '221126754'; -- 마포한강아이파크작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '232111177'; -- 구의2동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '246246487'; -- 별숲작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '249683410'; -- 압구정동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '263226775'; -- 해오름작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '338094733'; -- 방이2동새마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '365194572'; -- 상림책마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '388081228'; -- 하늘샘작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '399216209'; -- 신사동해오름작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '402384982'; -- 네이처힐3단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '406976999'; -- 답십리2동민들레작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '411798194'; -- 남서울중앙교회작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '420643543'; -- 위드영어전문작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '422726838'; -- 역삼2작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '439424483'; -- 쉴만한물가 희망 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '445602906'; -- 별밭작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '450352227'; -- 지혜의숲작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '454145515'; -- 초록숲작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '459774209'; -- 새별작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '461496883'; -- 반포별빛작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '462849098'; -- 천왕연지타운1단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '472438871'; -- 씨드작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '485112317'; -- 송정동늘푸른작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '490121296'; -- 가람작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '491038130'; -- 장안마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '517977261'; -- 꿈익는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '518819709'; -- DMC래미안e편한세상아파트1블럭작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '543569358'; -- 가재울지혜마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '581857315'; -- 홍은2동논골작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '587846259'; -- 방배2동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '624801608'; -- 난곡동책사랑작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '634946583'; -- 밤동산작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '635771490'; -- 서울숲옆다루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '640658309'; -- 방그리나작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '654741290'; -- 아름다운꿈작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '675085120'; -- 대한체육회작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '677807326'; -- 바라카작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '704634915'; -- 더바움문화예술작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '704798289'; -- 책뜰SH작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '705573244'; -- 꿈의숲작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '710174106'; -- 이태원글빛작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '720727668'; -- 도봉구청행복작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '723173691'; -- 고덕리엔파크3단지SH작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '724131611'; -- 로뎀북카페작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '724972842'; -- 회현동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '728467890'; -- 뚝섬 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '737686776'; -- 남가좌1동파랑새작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '741101809'; -- 중화작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '747071260'; -- 산마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '748642157'; -- 강일리버파크11단지행복책방SH작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '767211381'; -- 솔로몬작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '774684439'; -- 청소년문화공간JU역촌동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '779089688'; -- 서초글벗작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '804745068'; -- 모두행복작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '815062080'; -- 장안1동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '868537224'; -- 작은도서관사이
UPDATE places SET active = FALSE WHERE kakao_place_id = '877263482'; -- 남현동우리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '885521352'; -- 강남데시앙파크작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '899205945'; -- 사랑나눔 작은 도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '902537623'; -- 루씨작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '902886769'; -- 다온누리SH작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '909271848'; -- 역촌누리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '920579263'; -- 중구청 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '924568687'; -- 작은뜰작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '948931637'; -- 광희동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '962013054'; -- 초록동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '997498813'; -- 종이비행기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '999579008'; -- 테라스작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1013182143'; -- 합정사랑작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1033487091'; -- 필동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1049455730'; -- 전농2동뜨락작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1062737939'; -- 고척아이파크RD 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1064279928'; -- 가리봉동주민센터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1067908152'; -- 책향기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1068661612'; -- 지혜의등대 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1071741807'; -- 위례글숲작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1076186373'; -- LH수서1단지 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1099841917'; -- 어울림작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1106310503'; -- 중계사랑작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1120493285'; -- 작은도서관뜰
UPDATE places SET active = FALSE WHERE kakao_place_id = '1163082479'; -- 새아름작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1177221518'; -- 책뜰에작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1184578568'; -- 송파파크데일1단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1194079458'; -- 새자람작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1209993233'; -- 휴앤해피작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1229273387'; -- 정든마을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1240573225'; -- 시냇가작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1240877540'; -- 천연동하늘샘작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1244625235'; -- 장미작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1279384389'; -- 강남한신휴플러스8단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1288071491'; -- 열려라 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1288283675'; -- 꿈꾸는언덕작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1301029759'; -- 반포4동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1309016827'; -- 서울역센트럴자이아파트 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1315530472'; -- 항동주민센터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1328142429'; -- 오류1동주민센터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1340966884'; -- 일원본동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1355846800'; -- 서초더샵포레 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1377788800'; -- 양원역작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1389079902'; -- 겸재작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1395936186'; -- 꿈의숲롯데캐슬아파트작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1399635718'; -- 인권자람 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1400507649'; -- 소망작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1400690107'; -- 별빛누리 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1401293928'; -- 양평1동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1410618266'; -- 볏고을작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1412391460'; -- 신길1동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1418473829'; -- 모새미작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1421099942'; -- 호롱불작은도서관 (휴관중)
UPDATE places SET active = FALSE WHERE kakao_place_id = '1436864291'; -- 한강로동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1450048906'; -- 용산베르디움프렌즈작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1463955230'; -- 기쁨이자라는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1493541102'; -- 새꿈작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1496545584'; -- 책날다작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1501541657'; -- 에듀까페맘작은도서관 평창점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1502229117'; -- 신당5동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1507752203'; -- 열린작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1562365987'; -- 글마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1569856280'; -- 서림작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1570985901'; -- 초록나라작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1585492491'; -- 이편한세상서울대입구아파트2단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1586488618'; -- 요셉의원작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1588238377'; -- 네이처힐5단지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1651570067'; -- 책꾸러미작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1682027266'; -- 도로롱작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1686284446'; -- 대림아파트작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1694884748'; -- 더미소작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1700077995'; -- 장미마을소망작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1730106450'; -- 홍제3동문화촌작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1756214306'; -- 더브릿지작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1776926238'; -- 셰익스피어의작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1785617608'; -- 노원문화원작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1796823779'; -- 숨쉬기 좋은 공간, 숨숨 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1808258783'; -- 사피엔스작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1831066221'; -- 홍은1동 햇살작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1834570929'; -- 상상마루작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1837579647'; -- KB국민은행과함께하는나무작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1838323786'; -- 조롱박작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1857362297'; -- 반포2동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1861165998'; -- 삼전동 삼학사 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1864887852'; -- 서초포레스타3단지 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1867694732'; -- 물빛캐슬 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1901077041'; -- 이태원2동회나무작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1931789439'; -- 천왕이펜하우스6단지꿈터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1957389105'; -- 행궁마을 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1961472736'; -- 작은도서관만드는사람들
UPDATE places SET active = FALSE WHERE kakao_place_id = '1970529790'; -- 은천동 한울작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1972199661'; -- 행복터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1976092370'; -- 항동별빛맞이작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1987442807'; -- 마장동 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2006605133'; -- 금천가산퍼블릭 디자인작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2045069028'; -- 용두어울림작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2061922173'; -- 풍납1동 바람드리 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2065560830'; -- 은평노인종합복지관작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2066483912'; -- 약수동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2082409052'; -- 종이비행기작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2088204108'; -- 메아리작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2105065003'; -- 우물골작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2108963098'; -- 청소년푸르미르 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2113115980'; -- 꼴찌 만화방 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2113344856'; -- 잠실 참좋은 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2118859625'; -- 장충동작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2119010919'; -- 송파꿈꾸는작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2123739124'; -- 한내행복 작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2123865225'; -- 개봉2동주민센터작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2132679812'; -- 중곡교회작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2133306970'; -- 송파더센트레작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2135790230'; -- 북한산더샵아파트작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2141301341'; -- 하품작은도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2144924934'; -- 경동1960작은도서관

-- 작은도서관 숨김(공공데이터 종류가 작은도서관): 62곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '7912900'; -- 산돌어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '8996651'; -- 문정1동새마을문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '9148098'; -- 세곡도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '12542487'; -- 은평어린이영어도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '12825434'; -- 무수골도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '13561940'; -- 낙성대공원도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '14645283'; -- 쪼물왕국어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '17384234'; -- 서경로꿈마루도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '18478787'; -- 꿈마을도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '20945832'; -- 무지개영어도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811810'; -- 삼성도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811884'; -- 평강마을도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21811973'; -- 이문체육문화센터 어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812015'; -- 상암동문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812076'; -- 석관동새마을문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812103'; -- 책읽는나무의자
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812178'; -- 영광영재도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812185'; -- 대조꿈나무어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812188'; -- 응암도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812192'; -- 신사어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812213'; -- 예능도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812214'; -- 청운효자동북카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812217'; -- 나무와열매어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '21812237'; -- 성원아파트문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '23815933'; -- 삼청공원숲속도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '25782214'; -- 초록리본도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26214615'; -- 녹번만화도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325273'; -- 혜화마을북카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325293'; -- 인수동새마을문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '26325473'; -- 서교동문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '26818232'; -- 은행정책마당
UPDATE places SET active = FALSE WHERE kakao_place_id = '122024760'; -- 힐즈도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '208069466'; -- 폭포책방 아름인도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '264746407'; -- 새소망도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '435626166'; -- 고척교회도서관책마을
UPDATE places SET active = FALSE WHERE kakao_place_id = '443913504'; -- 석천문화관
UPDATE places SET active = FALSE WHERE kakao_place_id = '464094670'; -- 마음서랍 마을도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '509959816'; -- 서연푸른꿈터문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '698177137'; -- 숲속북카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '732403917'; -- 성북어린이청소년도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '750966461'; -- 오동숲속도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '766963095'; -- 수색한숲도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '822782236'; -- 잠원도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '918300231'; -- 수유3동새마을문고
UPDATE places SET active = FALSE WHERE kakao_place_id = '947472492'; -- 우리역사문화도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1062806186'; -- 숲도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1075243103'; -- 삼전나래어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1137995784'; -- 책깨비도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1222500757'; -- 한내지혜의숲도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1290981847'; -- 큰꿈도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1375105247'; -- 나눔플러스아름인도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1385964824'; -- 북카페도서관 다독다독 고분다리시장점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1497726394'; -- 은평청파도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1507831561'; -- 북카페도서관 다독다독 고덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1521127229'; -- 우리소리도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1573704659'; -- 이문어린이도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1689821822'; -- 운룡도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1796790994'; -- 세빛도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1799854458'; -- 세곡마루도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1840212607'; -- 양재너구리도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1962541575'; -- 상암월드컵파크11단지도서관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2000593320'; -- 북카페청마루

-- 카페 숨김(V903, 1km 칸마다 1곳만 남김): 949곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '2670508'; -- 비마이피스
UPDATE places SET active = FALSE WHERE kakao_place_id = '3431610'; -- 맨홀커피 웨스턴책방점
UPDATE places SET active = FALSE WHERE kakao_place_id = '5319894'; -- 닉슈타인커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '7870549'; -- 메이필드호텔 로얄마일
UPDATE places SET active = FALSE WHERE kakao_place_id = '7876611'; -- 무대륙
UPDATE places SET active = FALSE WHERE kakao_place_id = '8101536'; -- 코인 명동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '8714913'; -- 이낙근찹쌀떡베이커리 오금본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '10104174'; -- 프레스카
UPDATE places SET active = FALSE WHERE kakao_place_id = '11831570'; -- 일상
UPDATE places SET active = FALSE WHERE kakao_place_id = '12213928'; -- 브라질다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '12983445'; -- 김대기커피스쿨
UPDATE places SET active = FALSE WHERE kakao_place_id = '13274535'; -- 카페그랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '13302672'; -- 파젠다
UPDATE places SET active = FALSE WHERE kakao_place_id = '13324245'; -- 죠셉의커피나무
UPDATE places SET active = FALSE WHERE kakao_place_id = '13498947'; -- 봉순이네다락방
UPDATE places SET active = FALSE WHERE kakao_place_id = '13559984'; -- 그랜드인터컨티넨탈 서울파르나스 로비라운지&바
UPDATE places SET active = FALSE WHERE kakao_place_id = '14095755'; -- 사직동그가게
UPDATE places SET active = FALSE WHERE kakao_place_id = '15199463'; -- 그랑카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '15215423'; -- 줄리에뜨
UPDATE places SET active = FALSE WHERE kakao_place_id = '15355388'; -- 타로카페 드뷔시산장
UPDATE places SET active = FALSE WHERE kakao_place_id = '15602244'; -- 커피창고
UPDATE places SET active = FALSE WHERE kakao_place_id = '15713545'; -- 커피나누기
UPDATE places SET active = FALSE WHERE kakao_place_id = '15776398'; -- 봉화산커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '15918695'; -- 사미루
UPDATE places SET active = FALSE WHERE kakao_place_id = '15954181'; -- 꼬메노
UPDATE places SET active = FALSE WHERE kakao_place_id = '15985522'; -- 이미커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '16470972'; -- 커피생각
UPDATE places SET active = FALSE WHERE kakao_place_id = '16593753'; -- 커피메이플
UPDATE places SET active = FALSE WHERE kakao_place_id = '16704632'; -- 전통찻집 카페수요일
UPDATE places SET active = FALSE WHERE kakao_place_id = '17063917'; -- 산중다원
UPDATE places SET active = FALSE WHERE kakao_place_id = '17357175'; -- 오뗄두스 서래점
UPDATE places SET active = FALSE WHERE kakao_place_id = '17360666'; -- 페르에피스
UPDATE places SET active = FALSE WHERE kakao_place_id = '17369290'; -- 커피소녀
UPDATE places SET active = FALSE WHERE kakao_place_id = '17551253'; -- 엉클두
UPDATE places SET active = FALSE WHERE kakao_place_id = '17688746'; -- 커피베스코
UPDATE places SET active = FALSE WHERE kakao_place_id = '17892783'; -- 젠틀커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '18263855'; -- 마우스래빗
UPDATE places SET active = FALSE WHERE kakao_place_id = '18775204'; -- 향기나는굴뚝
UPDATE places SET active = FALSE WHERE kakao_place_id = '18826661'; -- 독수리다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '18845708'; -- 다원
UPDATE places SET active = FALSE WHERE kakao_place_id = '18857241'; -- 써니사이드
UPDATE places SET active = FALSE WHERE kakao_place_id = '18948117'; -- 칸트의시간 대치점
UPDATE places SET active = FALSE WHERE kakao_place_id = '19036772'; -- 터사랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '19038710'; -- 마이브라더스
UPDATE places SET active = FALSE WHERE kakao_place_id = '19153490'; -- 커피루소 청담점
UPDATE places SET active = FALSE WHERE kakao_place_id = '19232112'; -- 장꼬방
UPDATE places SET active = FALSE WHERE kakao_place_id = '19335678'; -- 카페앳
UPDATE places SET active = FALSE WHERE kakao_place_id = '19790882'; -- 카페피아트121
UPDATE places SET active = FALSE WHERE kakao_place_id = '19851373'; -- 카페드아야
UPDATE places SET active = FALSE WHERE kakao_place_id = '19879645'; -- 갤러리카페엔소
UPDATE places SET active = FALSE WHERE kakao_place_id = '19975170'; -- 가배미혼
UPDATE places SET active = FALSE WHERE kakao_place_id = '20091575'; -- 커피볶는곤이네집
UPDATE places SET active = FALSE WHERE kakao_place_id = '20233446'; -- 혼자두면장판뜯어서차린개카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '20459372'; -- 부빙
UPDATE places SET active = FALSE WHERE kakao_place_id = '20552305'; -- 파니스
UPDATE places SET active = FALSE WHERE kakao_place_id = '20632494'; -- 커피마지
UPDATE places SET active = FALSE WHERE kakao_place_id = '20809362'; -- 모카라비아
UPDATE places SET active = FALSE WHERE kakao_place_id = '21298407'; -- 미스터브리즈커피 남부터미널점
UPDATE places SET active = FALSE WHERE kakao_place_id = '21413482'; -- 카페원더
UPDATE places SET active = FALSE WHERE kakao_place_id = '21541642'; -- 미스랄라
UPDATE places SET active = FALSE WHERE kakao_place_id = '21551188'; -- 델마르
UPDATE places SET active = FALSE WHERE kakao_place_id = '21555755'; -- 오페라빈로스터스 양재본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '22400767'; -- 10꼬르소꼬모서울카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '22670590'; -- 이기석커피치즈케익가게
UPDATE places SET active = FALSE WHERE kakao_place_id = '23493321'; -- 커피브루어
UPDATE places SET active = FALSE WHERE kakao_place_id = '23634677'; -- 핸디엄커피 삼성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '23641354'; -- 카페러블리
UPDATE places SET active = FALSE WHERE kakao_place_id = '23960733'; -- 이리카페&파스타
UPDATE places SET active = FALSE WHERE kakao_place_id = '23979203'; -- 빈플래토
UPDATE places SET active = FALSE WHERE kakao_place_id = '23988324'; -- 카페1981
UPDATE places SET active = FALSE WHERE kakao_place_id = '24002625'; -- 리틀앤머치
UPDATE places SET active = FALSE WHERE kakao_place_id = '24046171'; -- 제이스파크
UPDATE places SET active = FALSE WHERE kakao_place_id = '24545891'; -- 소운빙 한티역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '24751230'; -- 엔드롱
UPDATE places SET active = FALSE WHERE kakao_place_id = '24752314'; -- 마라나타
UPDATE places SET active = FALSE WHERE kakao_place_id = '24944966'; -- 제비꽃다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '25115879'; -- 노블도그
UPDATE places SET active = FALSE WHERE kakao_place_id = '25840568'; -- 카페사계
UPDATE places SET active = FALSE WHERE kakao_place_id = '26235884'; -- 피오니 홍대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '26407008'; -- 더나우커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '26525540'; -- 카페21g
UPDATE places SET active = FALSE WHERE kakao_place_id = '26554486'; -- 땡땡이치는만화카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '26596600'; -- 이문동베이글 바이 크레이저
UPDATE places SET active = FALSE WHERE kakao_place_id = '26632709'; -- 알레아파리
UPDATE places SET active = FALSE WHERE kakao_place_id = '26804836'; -- 카페숨
UPDATE places SET active = FALSE WHERE kakao_place_id = '26809441'; -- 와이낫커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '26828818'; -- 루나더커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '26940135'; -- 더로스팅 정릉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '27049063'; -- 날보러와요
UPDATE places SET active = FALSE WHERE kakao_place_id = '27134673'; -- 스트라다146
UPDATE places SET active = FALSE WHERE kakao_place_id = '27220883'; -- 더마실카페 송파점
UPDATE places SET active = FALSE WHERE kakao_place_id = '27239174'; -- 커피블루그린
UPDATE places SET active = FALSE WHERE kakao_place_id = '27243780'; -- 경성커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '27244819'; -- 최가커피 자양점
UPDATE places SET active = FALSE WHERE kakao_place_id = '27251281'; -- 아토
UPDATE places SET active = FALSE WHERE kakao_place_id = '27262857'; -- 슬기네찻집
UPDATE places SET active = FALSE WHERE kakao_place_id = '27278291'; -- 슬로우파크
UPDATE places SET active = FALSE WHERE kakao_place_id = '27286587'; -- 카페돌체
UPDATE places SET active = FALSE WHERE kakao_place_id = '27290740'; -- 설나루
UPDATE places SET active = FALSE WHERE kakao_place_id = '27321598'; -- 카페다오
UPDATE places SET active = FALSE WHERE kakao_place_id = '27323132'; -- 카페바이트미
UPDATE places SET active = FALSE WHERE kakao_place_id = '27405406'; -- 뜰
UPDATE places SET active = FALSE WHERE kakao_place_id = '27408085'; -- 피에로커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '27410243'; -- 37.5시그니처 서래마을점
UPDATE places SET active = FALSE WHERE kakao_place_id = '27417766'; -- 연지다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '27464586'; -- 쉼스토리
UPDATE places SET active = FALSE WHERE kakao_place_id = '27487499'; -- 증가로커피공방
UPDATE places SET active = FALSE WHERE kakao_place_id = '27494588'; -- 아이엠베이글 공덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '27494808'; -- 커피버넷
UPDATE places SET active = FALSE WHERE kakao_place_id = '27497652'; -- 마놀린
UPDATE places SET active = FALSE WHERE kakao_place_id = '27506684'; -- 카페메리하하
UPDATE places SET active = FALSE WHERE kakao_place_id = '27513498'; -- 카페누마루
UPDATE places SET active = FALSE WHERE kakao_place_id = '27537286'; -- 더팬1913
UPDATE places SET active = FALSE WHERE kakao_place_id = '28175131'; -- 카페아마도
UPDATE places SET active = FALSE WHERE kakao_place_id = '31423008'; -- 워킹카우
UPDATE places SET active = FALSE WHERE kakao_place_id = '33873746'; -- 프로토콜 연희
UPDATE places SET active = FALSE WHERE kakao_place_id = '34147343'; -- 그레이스커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '42939404'; -- 숲속마을카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '45331515'; -- 잴밀
UPDATE places SET active = FALSE WHERE kakao_place_id = '50733951'; -- 메모
UPDATE places SET active = FALSE WHERE kakao_place_id = '53292857'; -- 943킹스크로스
UPDATE places SET active = FALSE WHERE kakao_place_id = '61966320'; -- 틴패낼리
UPDATE places SET active = FALSE WHERE kakao_place_id = '63260281'; -- 커피라이터
UPDATE places SET active = FALSE WHERE kakao_place_id = '63830056'; -- 플링크 압구정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '67126734'; -- 블랑커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '67178979'; -- 땅지베지
UPDATE places SET active = FALSE WHERE kakao_place_id = '67753695'; -- 란비
UPDATE places SET active = FALSE WHERE kakao_place_id = '67898018'; -- 차랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '68582100'; -- 포디
UPDATE places SET active = FALSE WHERE kakao_place_id = '70137265'; -- 안토 델리
UPDATE places SET active = FALSE WHERE kakao_place_id = '70270612'; -- 위커파크 이스트
UPDATE places SET active = FALSE WHERE kakao_place_id = '71268832'; -- 온고지신
UPDATE places SET active = FALSE WHERE kakao_place_id = '71825863'; -- 베리언스커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '73367412'; -- 마리나파크카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '82821043'; -- ueru
UPDATE places SET active = FALSE WHERE kakao_place_id = '83697966'; -- 카페렌토1975 더리버점
UPDATE places SET active = FALSE WHERE kakao_place_id = '84268936'; -- 가배도 신논현점
UPDATE places SET active = FALSE WHERE kakao_place_id = '85761587'; -- 비르투앤포르투나 평창점
UPDATE places SET active = FALSE WHERE kakao_place_id = '87323834'; -- 더스팟 패뷸러스
UPDATE places SET active = FALSE WHERE kakao_place_id = '89326341'; -- 카페 글로잉 cafe Glowing
UPDATE places SET active = FALSE WHERE kakao_place_id = '90143444'; -- 라크라센타
UPDATE places SET active = FALSE WHERE kakao_place_id = '94121535'; -- 버튼플레이
UPDATE places SET active = FALSE WHERE kakao_place_id = '94455789'; -- 실란트로커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '96305132'; -- 이야기더하기
UPDATE places SET active = FALSE WHERE kakao_place_id = '102439843'; -- 옥바 카페&바
UPDATE places SET active = FALSE WHERE kakao_place_id = '102843190'; -- 카페아에르
UPDATE places SET active = FALSE WHERE kakao_place_id = '103205235'; -- 우이사계
UPDATE places SET active = FALSE WHERE kakao_place_id = '103454485'; -- 카페11단지
UPDATE places SET active = FALSE WHERE kakao_place_id = '104777847'; -- 아너카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '104846297'; -- 오우뉴
UPDATE places SET active = FALSE WHERE kakao_place_id = '104975880'; -- 웨이스테이션
UPDATE places SET active = FALSE WHERE kakao_place_id = '113485097'; -- 위드마카롱
UPDATE places SET active = FALSE WHERE kakao_place_id = '113539217'; -- 힙힙허레이
UPDATE places SET active = FALSE WHERE kakao_place_id = '117445126'; -- 밀룸
UPDATE places SET active = FALSE WHERE kakao_place_id = '123184269'; -- 티틸
UPDATE places SET active = FALSE WHERE kakao_place_id = '123575123'; -- 당인리책발전소
UPDATE places SET active = FALSE WHERE kakao_place_id = '125446371'; -- 느티나무 자하연점
UPDATE places SET active = FALSE WHERE kakao_place_id = '126116817'; -- 위아커피컴퍼니
UPDATE places SET active = FALSE WHERE kakao_place_id = '132368169'; -- 카페뮬
UPDATE places SET active = FALSE WHERE kakao_place_id = '134118816'; -- 카펫 용산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '136061103'; -- 멜라흐
UPDATE places SET active = FALSE WHERE kakao_place_id = '136220881'; -- 셉
UPDATE places SET active = FALSE WHERE kakao_place_id = '136755383'; -- 리얼빈로스팅하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '139146810'; -- 눅스커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '139255003'; -- 느티나무 동원관점
UPDATE places SET active = FALSE WHERE kakao_place_id = '144533657'; -- 허밍버드
UPDATE places SET active = FALSE WHERE kakao_place_id = '145791269'; -- 어니언 성수
UPDATE places SET active = FALSE WHERE kakao_place_id = '146831394'; -- 소디스에스프레소바 서울역삼점
UPDATE places SET active = FALSE WHERE kakao_place_id = '148469115'; -- 뭉스벨리
UPDATE places SET active = FALSE WHERE kakao_place_id = '155498891'; -- 아우어쥬빌리
UPDATE places SET active = FALSE WHERE kakao_place_id = '158278695'; -- 녹음집
UPDATE places SET active = FALSE WHERE kakao_place_id = '163091594'; -- 금남커퓌
UPDATE places SET active = FALSE WHERE kakao_place_id = '163747045'; -- 빵떡
UPDATE places SET active = FALSE WHERE kakao_place_id = '164399287'; -- 카페디오이오
UPDATE places SET active = FALSE WHERE kakao_place_id = '167339544'; -- 카페 블레싱
UPDATE places SET active = FALSE WHERE kakao_place_id = '169086389'; -- 카페진정성 한강편커피하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '169593685'; -- 시네 목동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '172838723'; -- 인마이험블
UPDATE places SET active = FALSE WHERE kakao_place_id = '177201323'; -- 독블레스유
UPDATE places SET active = FALSE WHERE kakao_place_id = '179244712'; -- 꽁티드툴레아 도산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '181624929'; -- 디저트아카데미
UPDATE places SET active = FALSE WHERE kakao_place_id = '183944333'; -- 멜로우시티 1st
UPDATE places SET active = FALSE WHERE kakao_place_id = '197682732'; -- 블루룸
UPDATE places SET active = FALSE WHERE kakao_place_id = '207255393'; -- 니아이 커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '209363831'; -- 버터바닐라
UPDATE places SET active = FALSE WHERE kakao_place_id = '209699553'; -- 유아온
UPDATE places SET active = FALSE WHERE kakao_place_id = '211269833'; -- 카페여름의공원
UPDATE places SET active = FALSE WHERE kakao_place_id = '212413668'; -- 내자상회
UPDATE places SET active = FALSE WHERE kakao_place_id = '215515783'; -- 물론
UPDATE places SET active = FALSE WHERE kakao_place_id = '216150274'; -- 오누이
UPDATE places SET active = FALSE WHERE kakao_place_id = '225759406'; -- 누크 커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '226864748'; -- 플로레스타229
UPDATE places SET active = FALSE WHERE kakao_place_id = '229951312'; -- 아이갓에브리띵 송파글마루도서관점
UPDATE places SET active = FALSE WHERE kakao_place_id = '238674875'; -- 보드게임카페 아카이브
UPDATE places SET active = FALSE WHERE kakao_place_id = '241517923'; -- 조도
UPDATE places SET active = FALSE WHERE kakao_place_id = '243733683'; -- 덕수궁 리에제와플
UPDATE places SET active = FALSE WHERE kakao_place_id = '243882914'; -- 버터풀리
UPDATE places SET active = FALSE WHERE kakao_place_id = '246370372'; -- 커피볶는여자
UPDATE places SET active = FALSE WHERE kakao_place_id = '248030034'; -- 커피랩스로스터리 문래하우스디점
UPDATE places SET active = FALSE WHERE kakao_place_id = '248966980'; -- 라뿔
UPDATE places SET active = FALSE WHERE kakao_place_id = '249354220'; -- 북한산라운지
UPDATE places SET active = FALSE WHERE kakao_place_id = '257370402'; -- 리플렉트커피로스터스 로스팅 랩
UPDATE places SET active = FALSE WHERE kakao_place_id = '261694623'; -- 카페티버즈 강일점
UPDATE places SET active = FALSE WHERE kakao_place_id = '263900245'; -- 카페보니또 사당점
UPDATE places SET active = FALSE WHERE kakao_place_id = '264659822'; -- 옐로우인더화이트 김포국제공항국제선
UPDATE places SET active = FALSE WHERE kakao_place_id = '264892996'; -- 휴가
UPDATE places SET active = FALSE WHERE kakao_place_id = '269779063'; -- 모찌방
UPDATE places SET active = FALSE WHERE kakao_place_id = '272529762'; -- 폰트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '274440928'; -- 미애
UPDATE places SET active = FALSE WHERE kakao_place_id = '274924785'; -- 일공일이
UPDATE places SET active = FALSE WHERE kakao_place_id = '281190494'; -- 알렉스
UPDATE places SET active = FALSE WHERE kakao_place_id = '282089631'; -- 모럴즈
UPDATE places SET active = FALSE WHERE kakao_place_id = '286950758'; -- 미니말레커피뢰스터 주암점
UPDATE places SET active = FALSE WHERE kakao_place_id = '290466396'; -- 근린커피 상암점
UPDATE places SET active = FALSE WHERE kakao_place_id = '293334422'; -- 카페루틴
UPDATE places SET active = FALSE WHERE kakao_place_id = '295738267'; -- 브라운에비뉴
UPDATE places SET active = FALSE WHERE kakao_place_id = '296965319'; -- 브리오포레 베이커리카페 중계점
UPDATE places SET active = FALSE WHERE kakao_place_id = '297970895'; -- 누을
UPDATE places SET active = FALSE WHERE kakao_place_id = '300200311'; -- 메가후르츠 상계점
UPDATE places SET active = FALSE WHERE kakao_place_id = '308976139'; -- 쏭다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '308983214'; -- 더쌍화 본사
UPDATE places SET active = FALSE WHERE kakao_place_id = '317770403'; -- 몽클락
UPDATE places SET active = FALSE WHERE kakao_place_id = '320162875'; -- 상향선
UPDATE places SET active = FALSE WHERE kakao_place_id = '320882660'; -- 도트블랭킷
UPDATE places SET active = FALSE WHERE kakao_place_id = '322011877'; -- 카페 불암산
UPDATE places SET active = FALSE WHERE kakao_place_id = '324816528'; -- 오늘은지은다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '328817208'; -- 5TO7
UPDATE places SET active = FALSE WHERE kakao_place_id = '328850367'; -- 무음
UPDATE places SET active = FALSE WHERE kakao_place_id = '330154493'; -- 비클레비
UPDATE places SET active = FALSE WHERE kakao_place_id = '332575750'; -- 기린작업실
UPDATE places SET active = FALSE WHERE kakao_place_id = '332789092'; -- 희망카페 김포공항점
UPDATE places SET active = FALSE WHERE kakao_place_id = '339122660'; -- 카페1953위드오드리
UPDATE places SET active = FALSE WHERE kakao_place_id = '341099379'; -- 스티머스팩토리샵 서초
UPDATE places SET active = FALSE WHERE kakao_place_id = '341201519'; -- 디어데이
UPDATE places SET active = FALSE WHERE kakao_place_id = '349406544'; -- 퀜치커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '356361852'; -- 브로트짜이트
UPDATE places SET active = FALSE WHERE kakao_place_id = '357357059'; -- 커피 발보아 개포자이프레지던스점
UPDATE places SET active = FALSE WHERE kakao_place_id = '369790422'; -- 오오티
UPDATE places SET active = FALSE WHERE kakao_place_id = '375551127'; -- 솔리
UPDATE places SET active = FALSE WHERE kakao_place_id = '375701541'; -- 자스오브클레이
UPDATE places SET active = FALSE WHERE kakao_place_id = '376377854'; -- 카페위드디 창동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '377508116'; -- 카페쇼콜라
UPDATE places SET active = FALSE WHERE kakao_place_id = '386831406'; -- 샤오린
UPDATE places SET active = FALSE WHERE kakao_place_id = '391581728'; -- 오류동역4번출구카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '391849759'; -- 무무무
UPDATE places SET active = FALSE WHERE kakao_place_id = '394182195'; -- 카페후프
UPDATE places SET active = FALSE WHERE kakao_place_id = '394644903'; -- 카페멘디
UPDATE places SET active = FALSE WHERE kakao_place_id = '396606793'; -- 더설 공릉직영점
UPDATE places SET active = FALSE WHERE kakao_place_id = '401140368'; -- 홍팥집 양재점
UPDATE places SET active = FALSE WHERE kakao_place_id = '401292599'; -- 포컬포인트 서울역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '404600696'; -- 도토리소년
UPDATE places SET active = FALSE WHERE kakao_place_id = '407624791'; -- 카페노아
UPDATE places SET active = FALSE WHERE kakao_place_id = '408535272'; -- 다독다독 강일점
UPDATE places SET active = FALSE WHERE kakao_place_id = '409589446'; -- 마호가니 여의도점
UPDATE places SET active = FALSE WHERE kakao_place_id = '409746552'; -- 빈브라더스 파미에스테이션
UPDATE places SET active = FALSE WHERE kakao_place_id = '409777055'; -- 프럼크릭
UPDATE places SET active = FALSE WHERE kakao_place_id = '416667493'; -- 휘게라이프
UPDATE places SET active = FALSE WHERE kakao_place_id = '418312600'; -- 카페수
UPDATE places SET active = FALSE WHERE kakao_place_id = '420783841'; -- 모모커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '421163534'; -- 카툰플러스 잠실점
UPDATE places SET active = FALSE WHERE kakao_place_id = '425794374'; -- 카시코이
UPDATE places SET active = FALSE WHERE kakao_place_id = '428271652'; -- 카페비르케
UPDATE places SET active = FALSE WHERE kakao_place_id = '429781054'; -- 세컨클락
UPDATE places SET active = FALSE WHERE kakao_place_id = '430260916'; -- 스카이맨
UPDATE places SET active = FALSE WHERE kakao_place_id = '437380166'; -- 그리니치
UPDATE places SET active = FALSE WHERE kakao_place_id = '438848660'; -- 추탄카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '440020105'; -- 굿띵커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '441152273'; -- 뿡어당
UPDATE places SET active = FALSE WHERE kakao_place_id = '441282018'; -- 더머커피 대학동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '443847424'; -- 커피신념
UPDATE places SET active = FALSE WHERE kakao_place_id = '444716047'; -- 카페탈리스만
UPDATE places SET active = FALSE WHERE kakao_place_id = '447777208'; -- 스틸애즈에버
UPDATE places SET active = FALSE WHERE kakao_place_id = '447862448'; -- 카페더로비
UPDATE places SET active = FALSE WHERE kakao_place_id = '448338392'; -- 성내동커피집 온온
UPDATE places SET active = FALSE WHERE kakao_place_id = '454184029'; -- 카페사비나
UPDATE places SET active = FALSE WHERE kakao_place_id = '456592771'; -- 오우드
UPDATE places SET active = FALSE WHERE kakao_place_id = '457046426'; -- 공들인
UPDATE places SET active = FALSE WHERE kakao_place_id = '460216775'; -- 도토리 용산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '469431212'; -- 카페솔트
UPDATE places SET active = FALSE WHERE kakao_place_id = '470225390'; -- 히치커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '472982530'; -- 리본카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '473211511'; -- 어질인 왕십리역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '473803843'; -- 오아시스엉클
UPDATE places SET active = FALSE WHERE kakao_place_id = '474799651'; -- 봉연커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '475794814'; -- 칼버츠
UPDATE places SET active = FALSE WHERE kakao_place_id = '476059630'; -- 그로토
UPDATE places SET active = FALSE WHERE kakao_place_id = '478112901'; -- 리모트
UPDATE places SET active = FALSE WHERE kakao_place_id = '478366011'; -- GB스토어카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '481087092'; -- 릿커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '488013066'; -- 굽낭
UPDATE places SET active = FALSE WHERE kakao_place_id = '490022049'; -- 바호카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '492024805'; -- 라이크어시네마 석촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '494454590'; -- 더홀릭보드게임 금천점
UPDATE places SET active = FALSE WHERE kakao_place_id = '501741750'; -- 인덱스숍
UPDATE places SET active = FALSE WHERE kakao_place_id = '504184600'; -- 드로우 에스프레소바
UPDATE places SET active = FALSE WHERE kakao_place_id = '506374587'; -- 카페문도
UPDATE places SET active = FALSE WHERE kakao_place_id = '507311553'; -- 누데이크 하우스 노웨어 도산
UPDATE places SET active = FALSE WHERE kakao_place_id = '507866496'; -- 책다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '510787092'; -- 카페채그로
UPDATE places SET active = FALSE WHERE kakao_place_id = '511991724'; -- 스토어드커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '514403916'; -- 라운드브릭
UPDATE places SET active = FALSE WHERE kakao_place_id = '514604405'; -- 롱브레드 은평한옥마을점
UPDATE places SET active = FALSE WHERE kakao_place_id = '517442171'; -- 결
UPDATE places SET active = FALSE WHERE kakao_place_id = '520125205'; -- 메이커스유니온스퀘어
UPDATE places SET active = FALSE WHERE kakao_place_id = '522731160'; -- 궁전다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '523031514'; -- 멜랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '523052285'; -- 미스테리보드게임카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '525947265'; -- 커피익스체인지
UPDATE places SET active = FALSE WHERE kakao_place_id = '526945000'; -- 톰토
UPDATE places SET active = FALSE WHERE kakao_place_id = '527092975'; -- 파트원나이스
UPDATE places SET active = FALSE WHERE kakao_place_id = '527979817'; -- 사사커피LAB
UPDATE places SET active = FALSE WHERE kakao_place_id = '528544351'; -- 카페오롯
UPDATE places SET active = FALSE WHERE kakao_place_id = '529372818'; -- 늘봄카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '530432745'; -- 테일러커피 신사점
UPDATE places SET active = FALSE WHERE kakao_place_id = '530808096'; -- 밀상점
UPDATE places SET active = FALSE WHERE kakao_place_id = '534162384'; -- 앤드테라스 롯데백화점 김포공항점
UPDATE places SET active = FALSE WHERE kakao_place_id = '537015751'; -- 타이거브루스
UPDATE places SET active = FALSE WHERE kakao_place_id = '537966327'; -- 히크 엣 눙크
UPDATE places SET active = FALSE WHERE kakao_place_id = '543695567'; -- 사직커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '544300956'; -- 카페디콤마
UPDATE places SET active = FALSE WHERE kakao_place_id = '547284853'; -- 오르름
UPDATE places SET active = FALSE WHERE kakao_place_id = '550496093'; -- 디폴트밸류
UPDATE places SET active = FALSE WHERE kakao_place_id = '555102420'; -- 카페흘러
UPDATE places SET active = FALSE WHERE kakao_place_id = '555661577'; -- 세이지
UPDATE places SET active = FALSE WHERE kakao_place_id = '557279960'; -- 더블즈
UPDATE places SET active = FALSE WHERE kakao_place_id = '560241790'; -- 원앤온리커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '560668457'; -- 라트리
UPDATE places SET active = FALSE WHERE kakao_place_id = '562092737'; -- 아무튼겨울
UPDATE places SET active = FALSE WHERE kakao_place_id = '565345039'; -- 아마스빈 DMC수색점
UPDATE places SET active = FALSE WHERE kakao_place_id = '566078839'; -- 스택빈 신림봉천점
UPDATE places SET active = FALSE WHERE kakao_place_id = '566110042'; -- 요거브릭 석촌호수점
UPDATE places SET active = FALSE WHERE kakao_place_id = '566932126'; -- 카페뤽상부르
UPDATE places SET active = FALSE WHERE kakao_place_id = '568145104'; -- 산체스커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '575127783'; -- 라르
UPDATE places SET active = FALSE WHERE kakao_place_id = '577952717'; -- 페이지
UPDATE places SET active = FALSE WHERE kakao_place_id = '586007148'; -- 감각
UPDATE places SET active = FALSE WHERE kakao_place_id = '587436864'; -- 맨홀커피 웨스턴
UPDATE places SET active = FALSE WHERE kakao_place_id = '592552514'; -- 카우프로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '595329992'; -- 더홈서울
UPDATE places SET active = FALSE WHERE kakao_place_id = '596520774'; -- 애락
UPDATE places SET active = FALSE WHERE kakao_place_id = '597356302'; -- 서울호떡 송파직영점
UPDATE places SET active = FALSE WHERE kakao_place_id = '598439874'; -- 시스터즈쿠키
UPDATE places SET active = FALSE WHERE kakao_place_id = '606859218'; -- 언더그라운드커피웍스 정릉
UPDATE places SET active = FALSE WHERE kakao_place_id = '606933069'; -- 플라이팬커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '607409030'; -- 다락로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '608256516'; -- 5to7&구욱희씨 가산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '610340247'; -- 헤비로테이트
UPDATE places SET active = FALSE WHERE kakao_place_id = '610993395'; -- 피어커피 광희문점
UPDATE places SET active = FALSE WHERE kakao_place_id = '611314765'; -- 블랙빈스카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '613237428'; -- 테라로사 역삼역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '618174386'; -- 소요 서울
UPDATE places SET active = FALSE WHERE kakao_place_id = '620329297'; -- 로커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '622443628'; -- 카페차 수서역사점
UPDATE places SET active = FALSE WHERE kakao_place_id = '625354419'; -- 서림당
UPDATE places SET active = FALSE WHERE kakao_place_id = '628163295'; -- 다알리아
UPDATE places SET active = FALSE WHERE kakao_place_id = '634949268'; -- 커피폴
UPDATE places SET active = FALSE WHERE kakao_place_id = '634987874'; -- 37.5 시그니처 개포점
UPDATE places SET active = FALSE WHERE kakao_place_id = '635306818'; -- 꿀소담
UPDATE places SET active = FALSE WHERE kakao_place_id = '639286187'; -- 플로우커피웍스
UPDATE places SET active = FALSE WHERE kakao_place_id = '646908283'; -- 휘드카페 수락점
UPDATE places SET active = FALSE WHERE kakao_place_id = '648884625'; -- 카페율
UPDATE places SET active = FALSE WHERE kakao_place_id = '649227503'; -- 히어로스터 신도림점
UPDATE places SET active = FALSE WHERE kakao_place_id = '649348261'; -- 네마커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '651602143'; -- 버터글로브
UPDATE places SET active = FALSE WHERE kakao_place_id = '651944432'; -- 음아오
UPDATE places SET active = FALSE WHERE kakao_place_id = '656768014'; -- 반카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '656948782'; -- 그라운드62
UPDATE places SET active = FALSE WHERE kakao_place_id = '659749618'; -- Uig
UPDATE places SET active = FALSE WHERE kakao_place_id = '662801178'; -- 헤이림
UPDATE places SET active = FALSE WHERE kakao_place_id = '669253838'; -- 구움소리
UPDATE places SET active = FALSE WHERE kakao_place_id = '673288730'; -- 바크바
UPDATE places SET active = FALSE WHERE kakao_place_id = '673754924'; -- 프라페
UPDATE places SET active = FALSE WHERE kakao_place_id = '680511467'; -- 그렐린푸드&커피트럭
UPDATE places SET active = FALSE WHERE kakao_place_id = '686954579'; -- 블랙시드커피로스터스 선유도
UPDATE places SET active = FALSE WHERE kakao_place_id = '687890709'; -- 스태츠
UPDATE places SET active = FALSE WHERE kakao_place_id = '688344589'; -- 이문동커피집크럼블로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '689161715'; -- 펠어커피초코 본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '690404992'; -- 비비스
UPDATE places SET active = FALSE WHERE kakao_place_id = '692169996'; -- 알키미스타
UPDATE places SET active = FALSE WHERE kakao_place_id = '694279948'; -- 노지커피위스키바
UPDATE places SET active = FALSE WHERE kakao_place_id = '694410207'; -- 용왕산공원 숲속카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '694853375'; -- 크래킹커피 강동아이파크더리버몰점
UPDATE places SET active = FALSE WHERE kakao_place_id = '695239268'; -- 타이닐
UPDATE places SET active = FALSE WHERE kakao_place_id = '695757715'; -- 하이 트러스트
UPDATE places SET active = FALSE WHERE kakao_place_id = '698437894'; -- 마이머랭
UPDATE places SET active = FALSE WHERE kakao_place_id = '699332448'; -- 카페안젤로 은평성모점
UPDATE places SET active = FALSE WHERE kakao_place_id = '700254750'; -- 이너피스
UPDATE places SET active = FALSE WHERE kakao_place_id = '702849106'; -- 카페클레멘트
UPDATE places SET active = FALSE WHERE kakao_place_id = '703950615'; -- 커피레시피
UPDATE places SET active = FALSE WHERE kakao_place_id = '704585993'; -- 더빈마켓 신림점
UPDATE places SET active = FALSE WHERE kakao_place_id = '709881197'; -- 필그림커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '711066073'; -- 스윗하나
UPDATE places SET active = FALSE WHERE kakao_place_id = '714143832'; -- CAFE216
UPDATE places SET active = FALSE WHERE kakao_place_id = '716801125'; -- 노버든
UPDATE places SET active = FALSE WHERE kakao_place_id = '724888598'; -- 마이리틀베이크샵
UPDATE places SET active = FALSE WHERE kakao_place_id = '731642099'; -- 카테고릭 신세계백화점 강남점
UPDATE places SET active = FALSE WHERE kakao_place_id = '737014061'; -- 산노루 삼성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '744954012'; -- 아이아오
UPDATE places SET active = FALSE WHERE kakao_place_id = '748191174'; -- 써리얼벗나이스
UPDATE places SET active = FALSE WHERE kakao_place_id = '753016271'; -- 버터하이
UPDATE places SET active = FALSE WHERE kakao_place_id = '753723493'; -- 브라운팟
UPDATE places SET active = FALSE WHERE kakao_place_id = '754597409'; -- 킨폭스커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '755786259'; -- 다과정
UPDATE places SET active = FALSE WHERE kakao_place_id = '757366145'; -- 레이디언트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '760838849'; -- 카페디딤
UPDATE places SET active = FALSE WHERE kakao_place_id = '762630803'; -- 뚜띠한남
UPDATE places SET active = FALSE WHERE kakao_place_id = '764234734'; -- 카페고고스
UPDATE places SET active = FALSE WHERE kakao_place_id = '764290074'; -- 헬무트
UPDATE places SET active = FALSE WHERE kakao_place_id = '764307226'; -- 카페에클
UPDATE places SET active = FALSE WHERE kakao_place_id = '770355194'; -- 에르네스토
UPDATE places SET active = FALSE WHERE kakao_place_id = '771315559'; -- 느리미과자점
UPDATE places SET active = FALSE WHERE kakao_place_id = '771887951'; -- 카페 야벳
UPDATE places SET active = FALSE WHERE kakao_place_id = '771980400'; -- 그랜드워커힐서울 라이브러리
UPDATE places SET active = FALSE WHERE kakao_place_id = '772898615'; -- 카페 눈
UPDATE places SET active = FALSE WHERE kakao_place_id = '778003248'; -- 포터
UPDATE places SET active = FALSE WHERE kakao_place_id = '779650889'; -- 카페에덴
UPDATE places SET active = FALSE WHERE kakao_place_id = '783186421'; -- 블랙앤크림커피바
UPDATE places SET active = FALSE WHERE kakao_place_id = '784352499'; -- 마주이
UPDATE places SET active = FALSE WHERE kakao_place_id = '786346501'; -- 카페 흙
UPDATE places SET active = FALSE WHERE kakao_place_id = '788074044'; -- 커브커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '788347678'; -- 카페 만월경 송파위례점
UPDATE places SET active = FALSE WHERE kakao_place_id = '790919830'; -- 소낙
UPDATE places SET active = FALSE WHERE kakao_place_id = '791629311'; -- 까페뚜이
UPDATE places SET active = FALSE WHERE kakao_place_id = '799794172'; -- 뺑가비
UPDATE places SET active = FALSE WHERE kakao_place_id = '801287340'; -- 카페도도화
UPDATE places SET active = FALSE WHERE kakao_place_id = '802672214'; -- 빈원더스
UPDATE places SET active = FALSE WHERE kakao_place_id = '802877408'; -- 피읖
UPDATE places SET active = FALSE WHERE kakao_place_id = '803241359'; -- 제이든커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '809718908'; -- 카페더베네치아
UPDATE places SET active = FALSE WHERE kakao_place_id = '810834327'; -- 스톤앤워터
UPDATE places SET active = FALSE WHERE kakao_place_id = '815495510'; -- 토리만화카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '816957339'; -- 디라이트
UPDATE places SET active = FALSE WHERE kakao_place_id = '819601477'; -- 누디크
UPDATE places SET active = FALSE WHERE kakao_place_id = '822077689'; -- 뚜와무와 과자점
UPDATE places SET active = FALSE WHERE kakao_place_id = '822088399'; -- 카페바움758
UPDATE places SET active = FALSE WHERE kakao_place_id = '825347744'; -- 오소리베이커리
UPDATE places SET active = FALSE WHERE kakao_place_id = '836835001'; -- 비컴로스터리
UPDATE places SET active = FALSE WHERE kakao_place_id = '838724203'; -- 크림베이글 광장본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '839420850'; -- 스탠다드시스템
UPDATE places SET active = FALSE WHERE kakao_place_id = '841369143'; -- 근린커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '848944894'; -- 오하이오 커피하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '850714312'; -- 슬리트커피컴퍼니
UPDATE places SET active = FALSE WHERE kakao_place_id = '851705005'; -- 헬로우옐로우
UPDATE places SET active = FALSE WHERE kakao_place_id = '851969193'; -- 브루클린커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '852685039'; -- 베이크샵피봇
UPDATE places SET active = FALSE WHERE kakao_place_id = '857760341'; -- 에이설
UPDATE places SET active = FALSE WHERE kakao_place_id = '858676658'; -- 카페안나
UPDATE places SET active = FALSE WHERE kakao_place_id = '862753029'; -- 이일삼점
UPDATE places SET active = FALSE WHERE kakao_place_id = '865200507'; -- 에버그릭 서울대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '867163332'; -- 미도
UPDATE places SET active = FALSE WHERE kakao_place_id = '868216556'; -- 라비쉬
UPDATE places SET active = FALSE WHERE kakao_place_id = '871897654'; -- 트마리
UPDATE places SET active = FALSE WHERE kakao_place_id = '874421812'; -- 디어블라썸커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '877628364'; -- 안밀
UPDATE places SET active = FALSE WHERE kakao_place_id = '878944497'; -- 캠퍼스
UPDATE places SET active = FALSE WHERE kakao_place_id = '879915397'; -- 오버스토리
UPDATE places SET active = FALSE WHERE kakao_place_id = '882185162'; -- 카페이로
UPDATE places SET active = FALSE WHERE kakao_place_id = '890843625'; -- 개뿔
UPDATE places SET active = FALSE WHERE kakao_place_id = '891387166'; -- 리사르커피 장미점
UPDATE places SET active = FALSE WHERE kakao_place_id = '897190632'; -- 마을찻집고운울림
UPDATE places SET active = FALSE WHERE kakao_place_id = '897723194'; -- 다독다독 고덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '902454476'; -- 블랙다운커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '904923220'; -- 오후의 파이
UPDATE places SET active = FALSE WHERE kakao_place_id = '905594011'; -- 대청플레이스
UPDATE places SET active = FALSE WHERE kakao_place_id = '906970521'; -- 커피콜로리
UPDATE places SET active = FALSE WHERE kakao_place_id = '921191675'; -- 논오프 목동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '927360490'; -- 아로마로스터리
UPDATE places SET active = FALSE WHERE kakao_place_id = '927674027'; -- 엔터팟
UPDATE places SET active = FALSE WHERE kakao_place_id = '932315221'; -- 알렉산더커피스튜디오
UPDATE places SET active = FALSE WHERE kakao_place_id = '932991668'; -- 셀더빈
UPDATE places SET active = FALSE WHERE kakao_place_id = '933379229'; -- 칠커피바 샛강점
UPDATE places SET active = FALSE WHERE kakao_place_id = '934211608'; -- 도쵸
UPDATE places SET active = FALSE WHERE kakao_place_id = '937170524'; -- FFFFFF
UPDATE places SET active = FALSE WHERE kakao_place_id = '937917008'; -- 키지아 샌드위치카페 본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '941538435'; -- 언뎁트
UPDATE places SET active = FALSE WHERE kakao_place_id = '942959454'; -- 카페로이스
UPDATE places SET active = FALSE WHERE kakao_place_id = '945175465'; -- 카페플라워 도봉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '946194855'; -- 데어유고
UPDATE places SET active = FALSE WHERE kakao_place_id = '951377829'; -- 수플레닛
UPDATE places SET active = FALSE WHERE kakao_place_id = '952094038'; -- 냥이주택
UPDATE places SET active = FALSE WHERE kakao_place_id = '953596430'; -- 클러스터
UPDATE places SET active = FALSE WHERE kakao_place_id = '956088782'; -- 바스크
UPDATE places SET active = FALSE WHERE kakao_place_id = '957303892'; -- 필릿
UPDATE places SET active = FALSE WHERE kakao_place_id = '962096182'; -- 놀면묘하냥 은평점
UPDATE places SET active = FALSE WHERE kakao_place_id = '965456501'; -- 길카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '966554753'; -- 땡스오트 연남
UPDATE places SET active = FALSE WHERE kakao_place_id = '970366917'; -- 대조다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '972141606'; -- 빈티지204
UPDATE places SET active = FALSE WHERE kakao_place_id = '977194603'; -- 케어프리
UPDATE places SET active = FALSE WHERE kakao_place_id = '984672490'; -- 오브시에 방배점
UPDATE places SET active = FALSE WHERE kakao_place_id = '986543557'; -- 제이콥스라운지커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '994238761'; -- 카페눅눅
UPDATE places SET active = FALSE WHERE kakao_place_id = '1000691251'; -- 치즈당
UPDATE places SET active = FALSE WHERE kakao_place_id = '1004476075'; -- 베이글카페 문정법조단지점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1007479845'; -- 호탄
UPDATE places SET active = FALSE WHERE kakao_place_id = '1010511644'; -- 아노
UPDATE places SET active = FALSE WHERE kakao_place_id = '1011256721'; -- 더파이홀
UPDATE places SET active = FALSE WHERE kakao_place_id = '1011303107'; -- 플루이드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1017978029'; -- 커피브론즈로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1023280262'; -- 타입커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1028867402'; -- 헤일우드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1029990818'; -- 빠말
UPDATE places SET active = FALSE WHERE kakao_place_id = '1030363177'; -- 카페 고모레비
UPDATE places SET active = FALSE WHERE kakao_place_id = '1030591315'; -- 오린지
UPDATE places SET active = FALSE WHERE kakao_place_id = '1033004668'; -- 커피라운지55
UPDATE places SET active = FALSE WHERE kakao_place_id = '1034310319'; -- 티에프티커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1036938466'; -- 나달케이크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1038014089'; -- 포레스트하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1038327447'; -- 망원샌드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1039797847'; -- 섬광
UPDATE places SET active = FALSE WHERE kakao_place_id = '1040031571'; -- 올티드커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1040119941'; -- 디벙크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1044086314'; -- 백란
UPDATE places SET active = FALSE WHERE kakao_place_id = '1044639771'; -- 핑거커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1044865202'; -- 베이크디
UPDATE places SET active = FALSE WHERE kakao_place_id = '1050997290'; -- 레이지
UPDATE places SET active = FALSE WHERE kakao_place_id = '1052199421'; -- 베가 수서역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1052276092'; -- 카페640
UPDATE places SET active = FALSE WHERE kakao_place_id = '1053161576'; -- 모닝커피클럽
UPDATE places SET active = FALSE WHERE kakao_place_id = '1054275872'; -- 좋은날
UPDATE places SET active = FALSE WHERE kakao_place_id = '1055053824'; -- 필담 망원
UPDATE places SET active = FALSE WHERE kakao_place_id = '1055694738'; -- 카페브릭스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1058049487'; -- 포레스트커피앤펍
UPDATE places SET active = FALSE WHERE kakao_place_id = '1058308715'; -- 이루팜 강북번동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1058469561'; -- WOW만화카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1060699277'; -- 뭉게카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1065228229'; -- 오핀 로스터리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1071776478'; -- 아이갓에브리씽 서울동부지방검찰청점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1073084038'; -- 코피발리 연대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1075710677'; -- 티거래빗커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1076774313'; -- 빈칸 본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1083246832'; -- 포뮬라
UPDATE places SET active = FALSE WHERE kakao_place_id = '1088740295'; -- 카페라임
UPDATE places SET active = FALSE WHERE kakao_place_id = '1090064148'; -- 기미사
UPDATE places SET active = FALSE WHERE kakao_place_id = '1090164927'; -- 람
UPDATE places SET active = FALSE WHERE kakao_place_id = '1090973404'; -- 포틀리에
UPDATE places SET active = FALSE WHERE kakao_place_id = '1091304591'; -- 베통 성수
UPDATE places SET active = FALSE WHERE kakao_place_id = '1093511037'; -- 오렌지디스트릭트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1093856192'; -- 호랭이커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1093978225'; -- 유영정원
UPDATE places SET active = FALSE WHERE kakao_place_id = '1103943377'; -- 지스타디움
UPDATE places SET active = FALSE WHERE kakao_place_id = '1104045810'; -- 마이클커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1107824739'; -- 다쿠아랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '1113055244'; -- 산수유 북카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1113162121'; -- 망우로30
UPDATE places SET active = FALSE WHERE kakao_place_id = '1115090778'; -- 카페오아시스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1119216950'; -- 코지픽 구로본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1119413400'; -- 악소
UPDATE places SET active = FALSE WHERE kakao_place_id = '1122737194'; -- 보헤미안박이추커피 KBS점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1124340939'; -- 반트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1127566142'; -- 샤갈의눈내리는마을
UPDATE places SET active = FALSE WHERE kakao_place_id = '1128989913'; -- 성수동대림창고갤러리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1143736314'; -- 컴플리트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1151359939'; -- 라샤린파츠
UPDATE places SET active = FALSE WHERE kakao_place_id = '1151652295'; -- 한남작업실
UPDATE places SET active = FALSE WHERE kakao_place_id = '1153219774'; -- 혜커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1154772851'; -- 프릳츠 원서점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1165356803'; -- 커피가든
UPDATE places SET active = FALSE WHERE kakao_place_id = '1167906910'; -- 헐리우드 연세대본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1168065433'; -- 폼앤노말
UPDATE places SET active = FALSE WHERE kakao_place_id = '1171517835'; -- 블레스트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1172876946'; -- 시진커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1176557838'; -- 민잇
UPDATE places SET active = FALSE WHERE kakao_place_id = '1177060474'; -- 오우드서촌
UPDATE places SET active = FALSE WHERE kakao_place_id = '1177364635'; -- 더토트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1178886631'; -- 그린버튼
UPDATE places SET active = FALSE WHERE kakao_place_id = '1181902948'; -- 블루포트 서울대학교 글로벌학생생활관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1190248064'; -- 두구두구
UPDATE places SET active = FALSE WHERE kakao_place_id = '1192127749'; -- 커피스토어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1193286973'; -- 리프레쉬커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1193668113'; -- 필즈커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1200602899'; -- 명금탕
UPDATE places SET active = FALSE WHERE kakao_place_id = '1202950813'; -- 새라울
UPDATE places SET active = FALSE WHERE kakao_place_id = '1204304216'; -- 카페라이다
UPDATE places SET active = FALSE WHERE kakao_place_id = '1205540735'; -- 카페꼼마 합정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1214132642'; -- 카페플로라
UPDATE places SET active = FALSE WHERE kakao_place_id = '1215762160'; -- 유정임보이차
UPDATE places SET active = FALSE WHERE kakao_place_id = '1216873845'; -- 스윗오브유
UPDATE places SET active = FALSE WHERE kakao_place_id = '1217201792'; -- 카페비비
UPDATE places SET active = FALSE WHERE kakao_place_id = '1224056973'; -- 넥스트에디션 신림점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1224634413'; -- 푸가커피 로스터스 여의도서울상가점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1225199899'; -- 더커피 타워 방배점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1228245299'; -- 정화
UPDATE places SET active = FALSE WHERE kakao_place_id = '1230249495'; -- 카페 르떼베
UPDATE places SET active = FALSE WHERE kakao_place_id = '1232768434'; -- 카페 오르모어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1240798948'; -- 어제의나무
UPDATE places SET active = FALSE WHERE kakao_place_id = '1242584234'; -- 아미띠에
UPDATE places SET active = FALSE WHERE kakao_place_id = '1244441372'; -- 디에그 신내점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1245159916'; -- 킹고커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1246535644'; -- 포멜로빈 공덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1249699069'; -- 더커피컴퍼니
UPDATE places SET active = FALSE WHERE kakao_place_id = '1251588394'; -- 업투유
UPDATE places SET active = FALSE WHERE kakao_place_id = '1255965163'; -- 초석로스터스 한남
UPDATE places SET active = FALSE WHERE kakao_place_id = '1257027527'; -- 백억커피 시흥사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1261854503'; -- 카페로드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1263112969'; -- 잉디저트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1264344578'; -- 카페 트위그
UPDATE places SET active = FALSE WHERE kakao_place_id = '1266106667'; -- 브루잉이펙트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1271463265'; -- 커피더맨 추계예대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1272077006'; -- 선잠 서울
UPDATE places SET active = FALSE WHERE kakao_place_id = '1273239949'; -- 놀로스퀘어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1273245502'; -- 메종크로키
UPDATE places SET active = FALSE WHERE kakao_place_id = '1273391939'; -- 작은카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1276769233'; -- 수애뇨339
UPDATE places SET active = FALSE WHERE kakao_place_id = '1276894494'; -- 한정선 더현대서울점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1280147387'; -- 플린트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1281293008'; -- 백조다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '1284657419'; -- 호도루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1285150992'; -- 바마셀
UPDATE places SET active = FALSE WHERE kakao_place_id = '1285620041'; -- 카페 시벳
UPDATE places SET active = FALSE WHERE kakao_place_id = '1289020581'; -- 저스트로맨틱
UPDATE places SET active = FALSE WHERE kakao_place_id = '1290888966'; -- 호네
UPDATE places SET active = FALSE WHERE kakao_place_id = '1295077737'; -- 포스트빈컴퍼니
UPDATE places SET active = FALSE WHERE kakao_place_id = '1300242888'; -- 카페1월
UPDATE places SET active = FALSE WHERE kakao_place_id = '1302220326'; -- 도화아파트먼트 마포
UPDATE places SET active = FALSE WHERE kakao_place_id = '1310484727'; -- 구테로이테 청담점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1317233753'; -- 물다움
UPDATE places SET active = FALSE WHERE kakao_place_id = '1318399004'; -- 포엣룸
UPDATE places SET active = FALSE WHERE kakao_place_id = '1318925732'; -- 카페모리츠
UPDATE places SET active = FALSE WHERE kakao_place_id = '1319161148'; -- 브랜뉴하이몬드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1326852918'; -- 카페라또
UPDATE places SET active = FALSE WHERE kakao_place_id = '1328537535'; -- 쿠킴
UPDATE places SET active = FALSE WHERE kakao_place_id = '1331106218'; -- 라이스베이글하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1331265938'; -- 원베러커피 반포점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1333915704'; -- OOS
UPDATE places SET active = FALSE WHERE kakao_place_id = '1334880773'; -- 탑티어커피 노원역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1335186491'; -- 메모러블모먼트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1335272736'; -- 다용도실
UPDATE places SET active = FALSE WHERE kakao_place_id = '1336623745'; -- 오르빗
UPDATE places SET active = FALSE WHERE kakao_place_id = '1336727205'; -- 미니말레 커피뢰스터 양재본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1341032498'; -- 카페샐러빈
UPDATE places SET active = FALSE WHERE kakao_place_id = '1341052765'; -- COUP COFFEE 한국공항공사점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1349393694'; -- 문베어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1351592659'; -- 카페 라온
UPDATE places SET active = FALSE WHERE kakao_place_id = '1352221468'; -- 슬로미
UPDATE places SET active = FALSE WHERE kakao_place_id = '1361112322'; -- 카페느루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1362460809'; -- 민카인드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1364320372'; -- 푸른하늘은하수
UPDATE places SET active = FALSE WHERE kakao_place_id = '1365778397'; -- 커핀그루나루 올림픽홀점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1379554871'; -- 방배동커피상회
UPDATE places SET active = FALSE WHERE kakao_place_id = '1381675313'; -- 카페그린
UPDATE places SET active = FALSE WHERE kakao_place_id = '1384623359'; -- 책굼향기
UPDATE places SET active = FALSE WHERE kakao_place_id = '1386841418'; -- 까페여름
UPDATE places SET active = FALSE WHERE kakao_place_id = '1395098071'; -- 하루한알
UPDATE places SET active = FALSE WHERE kakao_place_id = '1396463331'; -- 카페원터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1398622935'; -- 카페오쎄
UPDATE places SET active = FALSE WHERE kakao_place_id = '1405304011'; -- 카페레포소
UPDATE places SET active = FALSE WHERE kakao_place_id = '1411540097'; -- 차차티클럽 창신한옥
UPDATE places SET active = FALSE WHERE kakao_place_id = '1415905244'; -- 탐석과사랑
UPDATE places SET active = FALSE WHERE kakao_place_id = '1416417858'; -- 파를린베리스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1419437580'; -- 영앤도터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1420530974'; -- 더원카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1424988476'; -- 모이카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1425312600'; -- 카페 달마이어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1425710826'; -- 베질루르 롯데몰은평점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1426103469'; -- 파브스커피로스터스 은평본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1426336200'; -- 희작
UPDATE places SET active = FALSE WHERE kakao_place_id = '1427828053'; -- 퍼블릭가든
UPDATE places SET active = FALSE WHERE kakao_place_id = '1429224581'; -- 아키비스트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1429329797'; -- 제니즈
UPDATE places SET active = FALSE WHERE kakao_place_id = '1430379462'; -- 언유주얼
UPDATE places SET active = FALSE WHERE kakao_place_id = '1430800006'; -- 홀리빈 카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1432538464'; -- 후문카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1436127355'; -- 파운드로컬
UPDATE places SET active = FALSE WHERE kakao_place_id = '1436418004'; -- 칠복상회로스터스 수유
UPDATE places SET active = FALSE WHERE kakao_place_id = '1437578764'; -- 키오스크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1438023700'; -- 심두
UPDATE places SET active = FALSE WHERE kakao_place_id = '1441616415'; -- 올덴브라운 동묘점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1442278053'; -- 카페둘셋 고덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1444383706'; -- 피콜로
UPDATE places SET active = FALSE WHERE kakao_place_id = '1445177908'; -- 응봉감성
UPDATE places SET active = FALSE WHERE kakao_place_id = '1446736462'; -- 아워베스트시즌
UPDATE places SET active = FALSE WHERE kakao_place_id = '1447732810'; -- 스트라다로스터스 공덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1448819605'; -- 책그리고
UPDATE places SET active = FALSE WHERE kakao_place_id = '1450746942'; -- 빌리엔젤 문정동대명사옥점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1451468881'; -- 차담
UPDATE places SET active = FALSE WHERE kakao_place_id = '1455370465'; -- 북카페레벤
UPDATE places SET active = FALSE WHERE kakao_place_id = '1456215258'; -- 쿄우커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1456335402'; -- 빈그로브 첨단산업센터점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1458658620'; -- 와피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1458950886'; -- 오오디커피랩
UPDATE places SET active = FALSE WHERE kakao_place_id = '1459016752'; -- 카페비온디앤
UPDATE places SET active = FALSE WHERE kakao_place_id = '1460095022'; -- 푸르파파 마곡수명산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1466542951'; -- 셀렉티드닉스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1467233113'; -- 녹사다리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1467415126'; -- 일주일
UPDATE places SET active = FALSE WHERE kakao_place_id = '1468065009'; -- 뎁트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1469058515'; -- 카페 콘띠오 ConTio
UPDATE places SET active = FALSE WHERE kakao_place_id = '1470508011'; -- 카페하인나
UPDATE places SET active = FALSE WHERE kakao_place_id = '1472751245'; -- 그라운드 플로어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1474135513'; -- 세라 에 미르틸리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1474373896'; -- 메이지커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1477573467'; -- 카페달망
UPDATE places SET active = FALSE WHERE kakao_place_id = '1481137456'; -- 조선빙고
UPDATE places SET active = FALSE WHERE kakao_place_id = '1484967366'; -- 오프투온
UPDATE places SET active = FALSE WHERE kakao_place_id = '1485721246'; -- 케일럽
UPDATE places SET active = FALSE WHERE kakao_place_id = '1494998512'; -- 본지르르 성수점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1500265032'; -- 타호커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1503709633'; -- 보사노바 베이커리랩 신정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1508011010'; -- 글로우
UPDATE places SET active = FALSE WHERE kakao_place_id = '1508416506'; -- 헤르츠커피로스팅
UPDATE places SET active = FALSE WHERE kakao_place_id = '1510994269'; -- 오로네로
UPDATE places SET active = FALSE WHERE kakao_place_id = '1512343132'; -- 펄스맥 고덕역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1515568469'; -- 카키문
UPDATE places SET active = FALSE WHERE kakao_place_id = '1520080778'; -- 던모스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1521291255'; -- 82년생김민경X카페르세
UPDATE places SET active = FALSE WHERE kakao_place_id = '1522557202'; -- 몽브루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1523431377'; -- 보틀커피 우리금융아트홀점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1525135223'; -- 로스톤
UPDATE places SET active = FALSE WHERE kakao_place_id = '1527134663'; -- 케이크숲
UPDATE places SET active = FALSE WHERE kakao_place_id = '1531312028'; -- 기쁜소식
UPDATE places SET active = FALSE WHERE kakao_place_id = '1531705779'; -- 바하마스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1533600224'; -- 더 플랜츠맵
UPDATE places SET active = FALSE WHERE kakao_place_id = '1538093132'; -- 카사데콩
UPDATE places SET active = FALSE WHERE kakao_place_id = '1538311845'; -- 마린커피 광장점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1538732887'; -- 민트비카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1543967418'; -- 북앤브루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1544788324'; -- 카페후르츠
UPDATE places SET active = FALSE WHERE kakao_place_id = '1548167355'; -- 케고
UPDATE places SET active = FALSE WHERE kakao_place_id = '1550708627'; -- 카페 장꼬방 우면점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1554012701'; -- 커피집 이공
UPDATE places SET active = FALSE WHERE kakao_place_id = '1556762402'; -- 동작구름카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1559187561'; -- 북파크라운지
UPDATE places SET active = FALSE WHERE kakao_place_id = '1561647650'; -- 누스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1562340833'; -- 더그레이디저트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1563493267'; -- 알레티아
UPDATE places SET active = FALSE WHERE kakao_place_id = '1565362632'; -- 오키키
UPDATE places SET active = FALSE WHERE kakao_place_id = '1565667844'; -- 빈스로드 상봉본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1574792589'; -- 서메
UPDATE places SET active = FALSE WHERE kakao_place_id = '1575044792'; -- 스티키플로어
UPDATE places SET active = FALSE WHERE kakao_place_id = '1575543638'; -- 카페문나잇
UPDATE places SET active = FALSE WHERE kakao_place_id = '1575782624'; -- 카페우디 용산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1576301094'; -- 마중물
UPDATE places SET active = FALSE WHERE kakao_place_id = '1576307139'; -- 선호
UPDATE places SET active = FALSE WHERE kakao_place_id = '1582351318'; -- 피넛커피로스터스 강동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1583873288'; -- 봄희커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1586037402'; -- 콤포타블 커피 궁정동
UPDATE places SET active = FALSE WHERE kakao_place_id = '1586193325'; -- 샘터카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1589980702'; -- 너츠담
UPDATE places SET active = FALSE WHERE kakao_place_id = '1590768123'; -- 코쿠
UPDATE places SET active = FALSE WHERE kakao_place_id = '1591155308'; -- 네뜨커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1592887328'; -- 크레스타운커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1593193993'; -- 인라이크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1598114752'; -- 고요한집
UPDATE places SET active = FALSE WHERE kakao_place_id = '1602893273'; -- 토끼의시골집
UPDATE places SET active = FALSE WHERE kakao_place_id = '1603785856'; -- 2층라이브러리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1606115963'; -- 루인
UPDATE places SET active = FALSE WHERE kakao_place_id = '1606590560'; -- 마일스톤 커피 한남
UPDATE places SET active = FALSE WHERE kakao_place_id = '1611616845'; -- 트키 도산
UPDATE places SET active = FALSE WHERE kakao_place_id = '1613455845'; -- 웰컴백커피 등촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1616149152'; -- 옐로우카멜
UPDATE places SET active = FALSE WHERE kakao_place_id = '1616741020'; -- 썬플라워베이크샵
UPDATE places SET active = FALSE WHERE kakao_place_id = '1617745391'; -- 아리디
UPDATE places SET active = FALSE WHERE kakao_place_id = '1623447606'; -- 프릳츠 장충점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1625442732'; -- 블랑쉬
UPDATE places SET active = FALSE WHERE kakao_place_id = '1627473874'; -- 룰커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1627898290'; -- 누볼라
UPDATE places SET active = FALSE WHERE kakao_place_id = '1629666261'; -- 흐르르
UPDATE places SET active = FALSE WHERE kakao_place_id = '1633557786'; -- 카페길
UPDATE places SET active = FALSE WHERE kakao_place_id = '1636889904'; -- 메리고라운드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1641810547'; -- 플레어비 도곡본점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1643017193'; -- 브루클린커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1646770011'; -- 오보타르트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1649399090'; -- 유로스타커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1651567842'; -- 밋보어 서울 by 에디션덴마크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1654704906'; -- 오프레스트 로스터리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1658634926'; -- 산보클럽
UPDATE places SET active = FALSE WHERE kakao_place_id = '1670739315'; -- 커피한약방 혜화점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1674050047'; -- 보더빌리지
UPDATE places SET active = FALSE WHERE kakao_place_id = '1674303882'; -- 더쉐이프
UPDATE places SET active = FALSE WHERE kakao_place_id = '1674431115'; -- 이음카페 중앙도서관점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1678198142'; -- 선데이아보
UPDATE places SET active = FALSE WHERE kakao_place_id = '1680140184'; -- 비미남경 미아점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1682165592'; -- 슬슬커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1686856940'; -- 모모양과
UPDATE places SET active = FALSE WHERE kakao_place_id = '1687863318'; -- 카페르세&BOP 용산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1688655704'; -- 로와이드 압구정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1688973510'; -- 카페우드진 마곡2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1692075386'; -- 콩당콩당
UPDATE places SET active = FALSE WHERE kakao_place_id = '1692834451'; -- 카드숲
UPDATE places SET active = FALSE WHERE kakao_place_id = '1693550895'; -- 폴인커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1697987787'; -- 레망도레 서래마을점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1698143190'; -- 오잇
UPDATE places SET active = FALSE WHERE kakao_place_id = '1698273818'; -- 뭇 로스터리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1701290058'; -- 비엔나커피센트럴
UPDATE places SET active = FALSE WHERE kakao_place_id = '1709532725'; -- 코지빌라커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1709558766'; -- 호랑이
UPDATE places SET active = FALSE WHERE kakao_place_id = '1710362669'; -- 시투
UPDATE places SET active = FALSE WHERE kakao_place_id = '1714721789'; -- 토치커피 삼성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1715211435'; -- 쮸뗌므
UPDATE places SET active = FALSE WHERE kakao_place_id = '1715480969'; -- 마중436
UPDATE places SET active = FALSE WHERE kakao_place_id = '1715555630'; -- 스위츠 루스트레
UPDATE places SET active = FALSE WHERE kakao_place_id = '1716117202'; -- 프리롤
UPDATE places SET active = FALSE WHERE kakao_place_id = '1716169530'; -- 윈썸35
UPDATE places SET active = FALSE WHERE kakao_place_id = '1717874799'; -- 마들106
UPDATE places SET active = FALSE WHERE kakao_place_id = '1721808079'; -- 단조
UPDATE places SET active = FALSE WHERE kakao_place_id = '1728139926'; -- 프롬카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1728818957'; -- 화창한오후카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1731910259'; -- 떼르조나
UPDATE places SET active = FALSE WHERE kakao_place_id = '1734478763'; -- 시즌
UPDATE places SET active = FALSE WHERE kakao_place_id = '1736009675'; -- 꽃담은케익
UPDATE places SET active = FALSE WHERE kakao_place_id = '1736201218'; -- 지유명차 은평뉴타운점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1738163461'; -- 타임
UPDATE places SET active = FALSE WHERE kakao_place_id = '1742757742'; -- 바오밥커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1746062602'; -- 마론
UPDATE places SET active = FALSE WHERE kakao_place_id = '1747117635'; -- 카페 산강
UPDATE places SET active = FALSE WHERE kakao_place_id = '1756181920'; -- 보사노바 커피로스터스 잠실점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1760788837'; -- 신양로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1763316391'; -- 카페진락
UPDATE places SET active = FALSE WHERE kakao_place_id = '1775568752'; -- 윤숲 후르츠산도점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1777701195'; -- 길고양이마을
UPDATE places SET active = FALSE WHERE kakao_place_id = '1780296549'; -- 비비드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1784875766'; -- 삼층로비
UPDATE places SET active = FALSE WHERE kakao_place_id = '1790001043'; -- 마을찻집 마주이야기
UPDATE places SET active = FALSE WHERE kakao_place_id = '1792935944'; -- 성수율 카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1796935990'; -- 카페 아지트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1797970569'; -- 카페공명 연남점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1800079360'; -- 수수가든카페 은평점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1805051864'; -- 스페이스헬레나
UPDATE places SET active = FALSE WHERE kakao_place_id = '1805770102'; -- 베르시
UPDATE places SET active = FALSE WHERE kakao_place_id = '1812186459'; -- 더설 잠실직영점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1813380706'; -- 카드샵와우
UPDATE places SET active = FALSE WHERE kakao_place_id = '1813648578'; -- 아이엠베이글 여의도점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1820591202'; -- 히어로보드게임카페 강남점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1827580219'; -- 서길동센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1830195259'; -- 레어그루브
UPDATE places SET active = FALSE WHERE kakao_place_id = '1831690197'; -- 플럭스커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1834846156'; -- 로야
UPDATE places SET active = FALSE WHERE kakao_place_id = '1836548966'; -- 우토포스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1838883297'; -- 더숲아카데미하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1839104474'; -- 더커피 퐁피두센터점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1840498464'; -- 하우스 커피 앤 디저트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1841391165'; -- 산호
UPDATE places SET active = FALSE WHERE kakao_place_id = '1842353169'; -- 시우어게인
UPDATE places SET active = FALSE WHERE kakao_place_id = '1845499812'; -- 공유 2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1847969794'; -- 포스톤즈 커피로스터스 삼청점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1849212281'; -- 체르보
UPDATE places SET active = FALSE WHERE kakao_place_id = '1856143951'; -- 티라노
UPDATE places SET active = FALSE WHERE kakao_place_id = '1857469491'; -- 카페 콘띠오
UPDATE places SET active = FALSE WHERE kakao_place_id = '1857538688'; -- 스타쿠빙
UPDATE places SET active = FALSE WHERE kakao_place_id = '1858172321'; -- 니어더스카이
UPDATE places SET active = FALSE WHERE kakao_place_id = '1863340025'; -- 커피하오
UPDATE places SET active = FALSE WHERE kakao_place_id = '1865729954'; -- 희서커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1866797136'; -- 더스크블루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1867484692'; -- 버터스푼
UPDATE places SET active = FALSE WHERE kakao_place_id = '1867708696'; -- 이티비티커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1868051683'; -- 커피앤스쿱
UPDATE places SET active = FALSE WHERE kakao_place_id = '1868867527'; -- 동빙고 2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1869449497'; -- 로코코무드
UPDATE places SET active = FALSE WHERE kakao_place_id = '1871554239'; -- 오구커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1872113102'; -- 더크림
UPDATE places SET active = FALSE WHERE kakao_place_id = '1872582481'; -- 운율커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1873428004'; -- 다온카페 불광동
UPDATE places SET active = FALSE WHERE kakao_place_id = '1873605515'; -- 숲오
UPDATE places SET active = FALSE WHERE kakao_place_id = '1873621118'; -- 숨카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1874168181'; -- 트래버틴 한남
UPDATE places SET active = FALSE WHERE kakao_place_id = '1874910506'; -- 카페밀크콩 하계점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1876148874'; -- 카페닛시
UPDATE places SET active = FALSE WHERE kakao_place_id = '1877004477'; -- 일월일일
UPDATE places SET active = FALSE WHERE kakao_place_id = '1882706147'; -- 대충유원지 인왕산
UPDATE places SET active = FALSE WHERE kakao_place_id = '1892463941'; -- 다미가한방카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1895909425'; -- 토미커피서울
UPDATE places SET active = FALSE WHERE kakao_place_id = '1898649838'; -- 오호당
UPDATE places SET active = FALSE WHERE kakao_place_id = '1902626626'; -- 우리행성
UPDATE places SET active = FALSE WHERE kakao_place_id = '1904248806'; -- 테이퍼드커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1909700524'; -- 카페숲
UPDATE places SET active = FALSE WHERE kakao_place_id = '1910390625'; -- 마하 한남
UPDATE places SET active = FALSE WHERE kakao_place_id = '1918514011'; -- 요거트맨 대치점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1926044933'; -- 도우터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1928040143'; -- 홍철책빵
UPDATE places SET active = FALSE WHERE kakao_place_id = '1928780638'; -- 킹콩커피빈
UPDATE places SET active = FALSE WHERE kakao_place_id = '1929678823'; -- 모래내 극락
UPDATE places SET active = FALSE WHERE kakao_place_id = '1936124575'; -- 쨍
UPDATE places SET active = FALSE WHERE kakao_place_id = '1937804309'; -- 카페사유
UPDATE places SET active = FALSE WHERE kakao_place_id = '1939745066'; -- 카페 안
UPDATE places SET active = FALSE WHERE kakao_place_id = '1941158076'; -- 작은따옴표 도림천점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1944000306'; -- 갤러리 카페 까루나
UPDATE places SET active = FALSE WHERE kakao_place_id = '1944220829'; -- 비스트롱커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1945481136'; -- 더설 노원직영점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1945894423'; -- 로네펠트티하우스 이케아강동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1948360416'; -- 일과
UPDATE places SET active = FALSE WHERE kakao_place_id = '1952398854'; -- 빌보드코리아하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1953269404'; -- 삼일청년카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1954793753'; -- 카페독산
UPDATE places SET active = FALSE WHERE kakao_place_id = '1956056099'; -- 멍뭉다방
UPDATE places SET active = FALSE WHERE kakao_place_id = '1959516004'; -- 플리퍼스 익선점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1965342185'; -- 커피스니퍼
UPDATE places SET active = FALSE WHERE kakao_place_id = '1966023163'; -- 찻집 순수
UPDATE places SET active = FALSE WHERE kakao_place_id = '1966846159'; -- 더베스트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '1968469832'; -- 아펜즈커피 서초교대역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1969224214'; -- 원두서점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1970495799'; -- 이오프
UPDATE places SET active = FALSE WHERE kakao_place_id = '1972886911'; -- 더하우스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1980415186'; -- 카페제이
UPDATE places SET active = FALSE WHERE kakao_place_id = '1985924234'; -- 서울물빛나루 13호 양재천 수변문화쉼터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1989079728'; -- 너디블루
UPDATE places SET active = FALSE WHERE kakao_place_id = '1990723810'; -- 하드앤빈스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1995545019'; -- 스홀리
UPDATE places SET active = FALSE WHERE kakao_place_id = '1995597085'; -- 카페세마
UPDATE places SET active = FALSE WHERE kakao_place_id = '1995791949'; -- 콤포타블 남산
UPDATE places SET active = FALSE WHERE kakao_place_id = '1998211435'; -- 컨피덴셜
UPDATE places SET active = FALSE WHERE kakao_place_id = '2002605651'; -- 도봉산커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2009165491'; -- 로스터리 쿠
UPDATE places SET active = FALSE WHERE kakao_place_id = '2015397398'; -- 낫컴플리트
UPDATE places SET active = FALSE WHERE kakao_place_id = '2016685130'; -- 톤톤
UPDATE places SET active = FALSE WHERE kakao_place_id = '2017883438'; -- 북앤레스트
UPDATE places SET active = FALSE WHERE kakao_place_id = '2020211248'; -- 가람커피로스터스
UPDATE places SET active = FALSE WHERE kakao_place_id = '2023185275'; -- 본지르르 연희
UPDATE places SET active = FALSE WHERE kakao_place_id = '2031003427'; -- 일커피 삼성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2034554825'; -- 프리퀄
UPDATE places SET active = FALSE WHERE kakao_place_id = '2035769042'; -- 테르트르
UPDATE places SET active = FALSE WHERE kakao_place_id = '2043541673'; -- 아파트먼트커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2047903591'; -- 대즐링
UPDATE places SET active = FALSE WHERE kakao_place_id = '2048334072'; -- 킷사텐 도봉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2052186105'; -- 나비잠안마의자 상암DMC점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2053718478'; -- 피카피카
UPDATE places SET active = FALSE WHERE kakao_place_id = '2053850220'; -- 카페포크
UPDATE places SET active = FALSE WHERE kakao_place_id = '2059699726'; -- 모나크
UPDATE places SET active = FALSE WHERE kakao_place_id = '2066163509'; -- 코르키
UPDATE places SET active = FALSE WHERE kakao_place_id = '2068241629'; -- 스트라이프커피 약수점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2072517519'; -- 95도씨 커피앤버블티 벽산6차점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2077134533'; -- 서로카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '2077832392'; -- 슈퍼말차 성수
UPDATE places SET active = FALSE WHERE kakao_place_id = '2078095229'; -- 데케드파크
UPDATE places SET active = FALSE WHERE kakao_place_id = '2079708590'; -- 비엔나커피하우스 방배점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2080882546'; -- 캐시미어커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2088000706'; -- 태산커피 녹번점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2089655966'; -- 바른커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2091585230'; -- 라프레아
UPDATE places SET active = FALSE WHERE kakao_place_id = '2092940562'; -- 노프커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2098534027'; -- 어반플랜트 한남대교점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2099871472'; -- 산하루
UPDATE places SET active = FALSE WHERE kakao_place_id = '2101939581'; -- 정오의공방
UPDATE places SET active = FALSE WHERE kakao_place_id = '2105594814'; -- 카페꼬숩
UPDATE places SET active = FALSE WHERE kakao_place_id = '2106084901'; -- 샌드워커
UPDATE places SET active = FALSE WHERE kakao_place_id = '2114608985'; -- 로스티드바이 금천점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2117770603'; -- 이피디저트
UPDATE places SET active = FALSE WHERE kakao_place_id = '2122641142'; -- 마레461
UPDATE places SET active = FALSE WHERE kakao_place_id = '2123211343'; -- 두즈커피
UPDATE places SET active = FALSE WHERE kakao_place_id = '2124277074'; -- 빛의라운지 워커힐지점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2124768638'; -- 포스톤즈 삼성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2124818185'; -- 화음
UPDATE places SET active = FALSE WHERE kakao_place_id = '2128075285'; -- 37.5 노원하계점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2131509710'; -- 카페홈즈 목동우성점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2133866208'; -- 약수터
UPDATE places SET active = FALSE WHERE kakao_place_id = '2133997323'; -- 애니파크 서초점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2135729409'; -- 루비의정원
UPDATE places SET active = FALSE WHERE kakao_place_id = '2137475002'; -- 우리들카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '2141723989'; -- 테이퍼드커피 옥수점

-- 스터디카페 숨김(V903, 3km 칸마다 1곳만 남김): 293곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '60259366'; -- 카공족 석계역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '61866418'; -- 서울역 회의실 소별관
UPDATE places SET active = FALSE WHERE kakao_place_id = '84223022'; -- 초심 홍대상수점
UPDATE places SET active = FALSE WHERE kakao_place_id = '100392969'; -- 카공족 공릉과기대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '104928809'; -- 블라썸스터디카페 숙대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '105987232'; -- 공본스터디카페 독립문역센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '111172318'; -- 멘토즈 서강대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '118519786'; -- 플랜에이스터디카페 서초교대센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '126992304'; -- 초심 강남도곡점
UPDATE places SET active = FALSE WHERE kakao_place_id = '173893260'; -- 스터디카페나무 1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '186653466'; -- 스터디카페 수
UPDATE places SET active = FALSE WHERE kakao_place_id = '205873070'; -- 시작스터디카페 금천구청역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '227028176'; -- 비원스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '227745164'; -- 멘토즈 양천고점
UPDATE places SET active = FALSE WHERE kakao_place_id = '245050712'; -- 카공족 응암역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '259611254'; -- 셀독24스터디카페 신반포점
UPDATE places SET active = FALSE WHERE kakao_place_id = '278853948'; -- 시작스터디카페 서초점
UPDATE places SET active = FALSE WHERE kakao_place_id = '278856532'; -- 타임유스터디카페 창동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '280152018'; -- 카공족 뚝섬점
UPDATE places SET active = FALSE WHERE kakao_place_id = '294579742'; -- 공부의신스터디카페 용산원효센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '307477020'; -- 카공족 신금호역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '325713033'; -- 카공족 답십리사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '328031225'; -- 제로그라운드
UPDATE places SET active = FALSE WHERE kakao_place_id = '333778069'; -- 셀스스터디룸 홍대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '343092883'; -- 카공족 어린이대공원역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '345425107'; -- 써밋스터디카페 서촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '349136221'; -- 공본스터디카페 은곡사거리센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '372597600'; -- 카공족 월곡역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '390712240'; -- 링크스터디카페 마장점
UPDATE places SET active = FALSE WHERE kakao_place_id = '431278900'; -- 카공족 석촌역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '442928481'; -- 결단 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '446151615'; -- 카공족 발산역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '450542682'; -- 일취월장 관리형 스터디카페 신월점
UPDATE places SET active = FALSE WHERE kakao_place_id = '450993401'; -- 강동 에스파시오 스터디룸
UPDATE places SET active = FALSE WHERE kakao_place_id = '455147308'; -- 공본스터디카페 불광센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '460504618'; -- 셀독24스터디카페 상왕십리역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '461602912'; -- 높은공간스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '467759511'; -- 디딤스터디카페 개포센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '480765952'; -- 스터디카페 더딩글 성신여대
UPDATE places SET active = FALSE WHERE kakao_place_id = '482330258'; -- 지공스터디카페 도림점
UPDATE places SET active = FALSE WHERE kakao_place_id = '485747730'; -- 루모스 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '486961225'; -- 위넌스터디카페 회기점
UPDATE places SET active = FALSE WHERE kakao_place_id = '488479552'; -- 단향스터디카페 수유센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '498559635'; -- 리프트업스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '522173987'; -- 공본스터디카페 녹번역센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '534728636'; -- 카공족 화랑점
UPDATE places SET active = FALSE WHERE kakao_place_id = '545998686'; -- 카공족 장안점
UPDATE places SET active = FALSE WHERE kakao_place_id = '557181425'; -- 세검정스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '572843591'; -- 노원역 스터디룸 스터디카페 더골스터디
UPDATE places SET active = FALSE WHERE kakao_place_id = '576441240'; -- 공본스터디카페 목동센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '580698675'; -- 지니24스터디카페 난곡점
UPDATE places SET active = FALSE WHERE kakao_place_id = '582432170'; -- 카공족 명일역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '603473533'; -- 초심 고척점
UPDATE places SET active = FALSE WHERE kakao_place_id = '614462745'; -- 모임공간 모락 사당점
UPDATE places SET active = FALSE WHERE kakao_place_id = '616207075'; -- 초심 중계은행사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '661862688'; -- 이노블스터디카페 헬리오석촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '661990475'; -- 봄날의서재 구파발역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '682711791'; -- 카공족 구로디지털단지역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '686129510'; -- 카공족 쌍문역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '692026762'; -- 카공족 길동역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '698032525'; -- 옴
UPDATE places SET active = FALSE WHERE kakao_place_id = '699284649'; -- 카공족 숙명여대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '743831477'; -- 망고스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '750265407'; -- 공본스터디카페 서강대센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '752108819'; -- 꿈공스터디카페 연대동문점
UPDATE places SET active = FALSE WHERE kakao_place_id = '774606185'; -- 카공족 까치산역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '783250571'; -- 멘토즈 봉은사역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '787319466'; -- 에이비씨스터디카페 가양센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '804586085'; -- 엘더스터디카페 이촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '822972639'; -- 인바이트 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '825362739'; -- 카공족 미아사거리역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '826809740'; -- 초심 등촌역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '835499944'; -- 단디스터디카페 온수골사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '838560261'; -- 카공족 우장산역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '842119078'; -- 카공족 성신여대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '854108938'; -- 시너지플레이스 스터디카페 행당무학여고점
UPDATE places SET active = FALSE WHERE kakao_place_id = '854956389'; -- 타임유스터디카페 방학중앙점
UPDATE places SET active = FALSE WHERE kakao_place_id = '860284305'; -- 세레니티스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '863650461'; -- 카공족 독산사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '870372369'; -- 셀스스터디룸 사당3번출구점
UPDATE places SET active = FALSE WHERE kakao_place_id = '886134066'; -- 비온탑스터디카페 영등포시장역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '906085102'; -- 초심스터디라운지 염창점
UPDATE places SET active = FALSE WHERE kakao_place_id = '910375352'; -- 감트리스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '915664581'; -- 카공족 연희점
UPDATE places SET active = FALSE WHERE kakao_place_id = '919257268'; -- 카공족 망원역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '920963412'; -- 트리니티 스터디카페 개포점
UPDATE places SET active = FALSE WHERE kakao_place_id = '930429629'; -- 플랜에이스터디카페 쌍문센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '941078716'; -- 합격스터디카페 마곡점
UPDATE places SET active = FALSE WHERE kakao_place_id = '948127359'; -- 해내다스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '969308709'; -- 카공족 대방역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '970744902'; -- 마이플레이스 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '970938346'; -- 카공족 개봉역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '982230813'; -- 멘토즈 천왕역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '985790530'; -- 다다르다 스터디카페 본사
UPDATE places SET active = FALSE WHERE kakao_place_id = '993744932'; -- 닥터스터디카페 양원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1006455074'; -- 엘힘스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1011809550'; -- 소월스터디카페 강변점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1013252283'; -- 셀독24스터디카페 신월점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1025873163'; -- 카공족 서울대벤처타운역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1027089371'; -- 올티칭스터디카페 미아뉴타운점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1031323364'; -- 카공족 장안삼거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1044885461'; -- 리바운드 은평수색점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1049858026'; -- 지공스터디카페 신정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1050572359'; -- 카공족 당곡사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1052011382'; -- 카공족 잠실새내점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1053626612'; -- 어라운드스터디카페 서초우면점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1057740168'; -- 리바운드 역삼점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1058307720'; -- 앤딩 스터디카페 오금점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1079986806'; -- 플라타너스 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1082449871'; -- 써밋스터디카페 이태원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1105154860'; -- 초심 한양대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1120422945'; -- 카공족 선유도역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1121778489'; -- 공본스터디카페 보광센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1124972015'; -- 공본스터디카페 상암센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1136707674'; -- 페블스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1150115811'; -- 그루스터디카페 돈암동센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1154018918'; -- 카공족 미아역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1167221894'; -- 어라운드스터디카페 중계역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1167542934'; -- 홈워크
UPDATE places SET active = FALSE WHERE kakao_place_id = '1173216014'; -- 카공족 길음점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1174280734'; -- 초심 목동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1176643332'; -- 타임유스터디카페 송파풍납점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1178685298'; -- 카공족 봉천역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1187818214'; -- 카공족 구산역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1188547721'; -- 어라운드스터디카페 구의점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1192144433'; -- 카공족 합정역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1200778275'; -- 누구나
UPDATE places SET active = FALSE WHERE kakao_place_id = '1203771403'; -- 클로버스터디카페 망원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1208640880'; -- 고잉스터디카페 둔촌센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1212264109'; -- 엘알마 역삼점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1215379030'; -- 단디스터디카페 노원역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1221793716'; -- 위넌스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1234456864'; -- 헤리티지 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1237890290'; -- 미라클스터디카페 수유센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1243362903'; -- 초심 목동중앙점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1246712378'; -- 멘토즈 스터디카페 서울묵동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1272118377'; -- 카공족 약수역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1273143702'; -- 올탑스터디카페 성균관대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1277473917'; -- 에이스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1281996558'; -- 카공족 문래점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1286004926'; -- 위퍼스트스터디카페 목동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1291277695'; -- 카공족 수유역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1300800952'; -- 카공족 신림역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1314149218'; -- 초심 성신여대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1317164439'; -- 시공스터디카페 양재1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1318139260'; -- 초심 고려대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1324601396'; -- 카공족 홍제역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1325345931'; -- 멘토즈 당산푸르지오점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1327483532'; -- 프리미엄 스터디카페 잠원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1334281123'; -- 초심 대치학원가사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1347304742'; -- 비에이블스터디카페 마포도화센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1351907981'; -- 에임플러스스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1358405770'; -- 엘림스터디카페 신방화역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1379727536'; -- 멘토즈스터디카페 응암백련산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1390447073'; -- 멘토즈 송파문정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1391872481'; -- 비허밍스터디카페 가맹본부
UPDATE places SET active = FALSE WHERE kakao_place_id = '1392257126'; -- 카공족 망우역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1393102497'; -- 카공족 신풍역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1394822811'; -- 카공족 강서구청점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1401100767'; -- 독서당스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1402322849'; -- 카공족 사가정역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1402628864'; -- 알지스터디플렉스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1410599171'; -- 공본스터디카페 전농센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1414702282'; -- 링크스터디카페 남산타운점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1423867899'; -- 작심스터디카페 가산퍼블릭점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1428169960'; -- 디디스터디카페 둔촌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1441288268'; -- 행운스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1443827423'; -- 어라운드스터디카페 서울대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1450589305'; -- 멘토즈 선릉역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1464260782'; -- 어라운드스터디카페 송파개롱역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1473191988'; -- 초심 신내동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1481798215'; -- 두스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1482621453'; -- 멘토즈스터디카페 공릉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1498624676'; -- 카공족 고대안암점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1500666467'; -- 디딤스터디카페 워크라운지 거여점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1505007894'; -- 위넌스터디카페 뚝섬역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1508537850'; -- 아레아스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1510861995'; -- 카공족 서울대입구역 1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1515320955'; -- 카공족 창동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1524010029'; -- 시엘스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1529428843'; -- 내공관리형 스터디카페 압구정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1529995711'; -- 지니24스터디카페 가재울DMC점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1538488227'; -- 모어댄스터디카페 낙성대1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1540244298'; -- 작심스터디 카페 구의사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1541203186'; -- 카공족 보라매역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1543566289'; -- 위넌스터디카페 천호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1544683040'; -- 비워크 서울
UPDATE places SET active = FALSE WHERE kakao_place_id = '1548419837'; -- 열정공장
UPDATE places SET active = FALSE WHERE kakao_place_id = '1557194503'; -- 미라클룸앤라운지 정동센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1563954075'; -- 리얼스터디카페 이촌2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1565159258'; -- 더작심스터디카페 구로거리공원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1571268150'; -- 스터디카페공간
UPDATE places SET active = FALSE WHERE kakao_place_id = '1584196577'; -- 카공족 종암점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1589514280'; -- 하우스터디독서실 삼전센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1592942935'; -- 아공스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1594240238'; -- 초월스터디카페 당고개점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1594725346'; -- 아이블스터디카페 구로대림점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1600747247'; -- 집중독서실스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1605144043'; -- 스페이스액트
UPDATE places SET active = FALSE WHERE kakao_place_id = '1611884263'; -- 앤딩스터디카페 북가좌점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1622823259'; -- 초심 고덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1627906896'; -- 아인스스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1644207742'; -- 카공족 중랑역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1648644972'; -- 어라운드스터디카페 상일점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1665329800'; -- 스터디고 난곡점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1665424695'; -- 카공족 화곡역1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1666971794'; -- 열공다방 스터디카페 꿈의숲점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1671766683'; -- 멘토즈 강남일원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1674379332'; -- 랭스영 강남
UPDATE places SET active = FALSE WHERE kakao_place_id = '1679526186'; -- 내공관리형스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1680258462'; -- 헤이든스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1684016422'; -- 카공족 목동사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1684629754'; -- 이노블스터디카페 잠실삼전역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1685766287'; -- 감자스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1697892204'; -- 카공족 상봉역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1709171082'; -- 플랜에이스터디카페 신풍역썬프라자 센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1711229875'; -- 리얼스터디카페 용산역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1715471281'; -- 카공족 마들역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1717091840'; -- 멘토즈 신월신곡점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1721748115'; -- 스페이스나인스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1724670632'; -- 초심 구의점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1730147307'; -- 화이트펜슬 스터디카페 가산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1734155163'; -- 위넌스터디카페 장안센터2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1737825433'; -- 예스스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1741053303'; -- 멘토즈스터디카페 송파거여점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1755421134'; -- 공본스터디카페 홍은센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1765400166'; -- 탑스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1769856206'; -- 스터디룸 채움
UPDATE places SET active = FALSE WHERE kakao_place_id = '1770571106'; -- 시작스터디카페 위례장지천공원점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1772891091'; -- 파토스아카데미아 워크&스터디스페이스
UPDATE places SET active = FALSE WHERE kakao_place_id = '1788800890'; -- 멘토즈 청담점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1789136801'; -- 그루스터디카페 구일센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1794050835'; -- 홀릭스터디카페 구로점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1798567158'; -- 모빅회관
UPDATE places SET active = FALSE WHERE kakao_place_id = '1802339237'; -- 카공족 신도림역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1805902897'; -- 초심 석계역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1828904578'; -- 카공족 논현역 1호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1837087971'; -- 타임유스터디카페 가양역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1837863900'; -- 플랜스터디카페 면목점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1853490215'; -- 카공족 신정네거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1855434220'; -- 초심 하계점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1858275188'; -- 멘토즈 강북번동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1871225518'; -- 카공족 송파사거리점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1876311333'; -- 단심 스터디카페 마포공덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1888188623'; -- 그루스터디카페 은평선일초센터
UPDATE places SET active = FALSE WHERE kakao_place_id = '1908248877'; -- 어라운드스터디카페 정릉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1909926680'; -- 지운스터디카페 구일역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1915113150'; -- 아로스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1922715358'; -- 지공스터디카페 수유점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1925366481'; -- 공간더하기 스터디카페 강남타워점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1925861908'; -- 카공족 마곡나루점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1935397897'; -- 이룸 스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1939438360'; -- 카공족 천호역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1948058037'; -- 타임유스터디카페 방학점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1952197263'; -- 리게인스터디카페 동덕여대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1958138074'; -- 도곡서우스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1959161783'; -- 카공족 영등포당산점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1967410226'; -- 공부습관 관리형 스터디센터 고덕점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1968946721'; -- 어라운드스터디카페 자양점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1972907471'; -- 카공족 봉천현대시장점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1975004387'; -- 타임유스터디카페 상일동역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1980173223'; -- 시너지플레이스스터디카페 도봉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1984410136'; -- 루트스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1986980410'; -- 올케어관리형스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '1992133620'; -- 카공족 이대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1993434429'; -- 로하스터디카페 송파문정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '1998583502'; -- 카공족 군자역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2000816124'; -- 엘더스터디카페 오류동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2012898254'; -- 멘토즈 잠실푸르지오점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2017483522'; -- 에스랩 스터디카페 & 스터디룸 개포직영점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2023403911'; -- 비에이블스터디카페 압구정점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2023771473'; -- 카공족 먹골역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2024312896'; -- 카공족 외대점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2028252277'; -- 지니24스터디카페 정릉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2036322421'; -- 지공스터디카페 군자점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2042682666'; -- 위넌스터디카페 면목역점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2042913792'; -- 화이트펜슬스터디카페 서초방배동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2043416995'; -- 지식의숲스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '2048756265'; -- 궁극의창작공간 스터디카페 선릉점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2050383805'; -- 카공족 은평구청점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2053855031'; -- 어라운드스터디카페 목동점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2055861077'; -- 카공족 신림역2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2069979663'; -- 코너스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '2073848684'; -- 지공스터디카페 광장점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2085310722'; -- 카공족 강서화곡로점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2088294435'; -- 초심 광진구청점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2089525874'; -- 어라운드스터디카페 금호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2095553564'; -- 셀독24스터디카페 고척점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2104624647'; -- 단디스터디카페 중계2호점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2106107660'; -- 공라밸스터디카페
UPDATE places SET active = FALSE WHERE kakao_place_id = '2115667151'; -- 일취월장관리형스터디카페 목동1관
UPDATE places SET active = FALSE WHERE kakao_place_id = '2136571103'; -- 카공족 휘경점
UPDATE places SET active = FALSE WHERE kakao_place_id = '2139694897'; -- 카공족 회기경희대점

-- 아직 열지 않은 곳 숨김(이름의 괄호 안에 "예정"): 5곳
UPDATE places SET active = FALSE WHERE kakao_place_id = '34236158'; -- 온수근린공원 (2026년 12월 예정)
UPDATE places SET active = FALSE WHERE kakao_place_id = '634189251'; -- 신세계백화점 수서역점(2029년예정)
UPDATE places SET active = FALSE WHERE kakao_place_id = '989142745'; -- 증권박물관 (2028년 4월 예정)
UPDATE places SET active = FALSE WHERE kakao_place_id = '1428605478'; -- 국립한국문학관 (2027년 4월 예정)
UPDATE places SET active = FALSE WHERE kakao_place_id = '1498489534'; -- 서울시립김병주도서관 (2027년 9월 예정)

-- 국보·사적·사적및명승: 500점, 뽈뽈 추천: 11곳
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '8075129'; -- 종묘
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '8192087'; -- 구 러시아공사관
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '8429014'; -- 양천고성지
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '8465462'; -- 운현궁
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '10166255'; -- 경희궁
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '10305191'; -- 덕수궁
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '10771162'; -- 창덕궁
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '11156260'; -- 창경궁
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '12639145'; -- 서울 남현동 요지
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '17091814'; -- 성균관
UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '18619553'; -- 경복궁

-- 보물·시도 지정: 400점: 5곳
UPDATE places SET reward_point = 400 WHERE kakao_place_id = '7899027'; -- 보신각
UPDATE places SET reward_point = 400 WHERE kakao_place_id = '8623102'; -- 황학정
UPDATE places SET reward_point = 400 WHERE kakao_place_id = '12706716'; -- 월산대군이정태실
UPDATE places SET reward_point = 400 WHERE kakao_place_id = '14876832'; -- 조계사
UPDATE places SET reward_point = 400 WHERE kakao_place_id = '1134329840'; -- 홍건익가옥

-- 주요 공원: 200점, 뽈뽈 추천: 86곳
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7813543'; -- 달맞이근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7832114'; -- 도산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7867895'; -- 명일공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7875438'; -- 문화예술공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7888168'; -- 발바닥공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7888198'; -- 방화근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7890351'; -- 배봉산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7902712'; -- 불광근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7963516'; -- 송파나루공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7964572'; -- 세종로공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7982851'; -- 아시아공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '7998230'; -- 염창공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8010790'; -- 영등포공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8014188'; -- 오동근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8023565'; -- 올림픽공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8051379'; -- 인왕산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8071837'; -- 중마루공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8126969'; -- 간데메공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8169381'; -- 훈련원공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8213190'; -- 궁동공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8229674'; -- 길동생태공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8246129'; -- 남산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8253524'; -- 낙산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8471638'; -- 용산가족공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8491685'; -- 오금공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8521177'; -- 우장산 공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8581787'; -- 청담근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8625328'; -- 탑골공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '8650925'; -- 개웅산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10166807'; -- 고척근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10212119'; -- 금호근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10246086'; -- 대모산도시자연공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10353868'; -- 마로니에공원(대학로)
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10478588'; -- 성북공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10495717'; -- 서대문독립공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10549787'; -- 숭인근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10565584'; -- 손기정체육공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10567785'; -- 솔밭근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10623090'; -- 와우공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10625168'; -- 용마폭포공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10627174'; -- 와룡공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '10955757'; -- 효창공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11093596'; -- 도곡근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11147911'; -- 삼청공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11202762'; -- 일자산허브천문공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11321061'; -- 북서울꿈의숲
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11331488'; -- 서울숲
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11345935'; -- 매헌시민의숲
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11358098'; -- 여의도공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11434852'; -- 서울창포원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '11546846'; -- 사직근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '15135431'; -- 계남근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '15143273'; -- 천호근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17014439'; -- 감로천생태공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17163566'; -- 선유도공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17384609'; -- 월천공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17384792'; -- 초안산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17385257'; -- 금천체육공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '17504771'; -- 용두공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '18164705'; -- 서서울호수공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '18215699'; -- 허준근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '18223008'; -- 샛마을근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '18384817'; -- 신사근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '18384821'; -- 향림근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '19837212'; -- 중랑캠핑숲
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '19922739'; -- 상암근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '22015464'; -- 서일대뒷산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '22895675'; -- 문정근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '23282101'; -- 궁산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '24040434'; -- 사육신공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '24213013'; -- 천마근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '25043745'; -- 용왕산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '25969674'; -- 금천폭포공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '26127662'; -- 쌍문근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '26434833'; -- 관악산샘말공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '27280417'; -- 봉화산근린공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '27294493'; -- 갈산공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '27459153'; -- 문화비축기지
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '311823780'; -- 광평공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '333964697'; -- 북악산도시자연공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '577293880'; -- 우면산도시자연공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '646142341'; -- 어린이대공원 포시즌가든
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '849591618'; -- 초안산생태공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '1122658495'; -- 율현공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '1443417415'; -- 서울식물원 호수공원
UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '1627687693'; -- 청량근린공원

-- 스터디카페(남은 곳): 100점: 74곳
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '16622378'; -- 미플
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '26202307'; -- 원효로 청소년공부방
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '27286357'; -- 피앤티스퀘어
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '31341109'; -- 타임유스터디카페 창동프리미엄점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '32275138'; -- 카공족 빌리지 공릉점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '41441043'; -- 카공족 신대방역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '48560543'; -- 스터디카페J
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '54207833'; -- 카공족 정릉시장점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '57920694'; -- 시작스터디카페 양재시민의숲역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '60463398'; -- 미라클스터디카페 은평진관센터
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '69824382'; -- 작심스터디 카페 삼성중앙역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '73275506'; -- 어라운드스터디카페 강일점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '73630430'; -- 카공족 교대역2호점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '76402907'; -- 그린 스터디카페 시흥삼익점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '80574590'; -- 모어댄스터디카페 금호점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '86272745'; -- 멘토즈 서울시립대점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '86843144'; -- 멘토즈 수락산역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '91273279'; -- 지공스터디카페 개봉1호점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '104306757'; -- 리바운드 충정로점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '110363099'; -- 썬스터디카페 독산점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '111895437'; -- 어라운드스터디카페 답십리점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '118064282'; -- 사계스터디카페 중앙대점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '122441209'; -- 사진서가
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '126754820'; -- 예스터디카페
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '130108899'; -- 카공족 삼전역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '140997358'; -- 카공족 연신내역1호점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '154946081'; -- 카공족 명지대점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '159325711'; -- 카공족 방이점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '202667184'; -- 작업실 SEOUL 토니씨의 작업실
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '206759557'; -- 카공족 당산역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '207854062'; -- DCT 스터디카페 상왕십리점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '248352144'; -- 초심 등촌점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '253729346'; -- 지니24스터디카페 신도림점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '260461449'; -- 카공족 상계역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '296284861'; -- 공본스터디카페 무악재센터
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '314609591'; -- 공본스터디카페 세곡센터
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '322659007'; -- 카공족 건대로데오점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '338929460'; -- 카공피플 봉천점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '373991024'; -- 카공족 암사역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '375596361'; -- 한강청소년공부방
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '391999383'; -- 멘토즈 성내점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '409338294'; -- 이룸24스터디카페
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '431578229'; -- 올탑스터디카페 망원점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '434597508'; -- 101워크앤스터디 방이점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '437128074'; -- 멘토즈 신도림점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '444278458'; -- 카공족 한성대입구역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '458901742'; -- 카공족 내방역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '502972875'; -- 멘토즈 노원 월계점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '519686134'; -- 킹스크로스 스터디카페 방배점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '525952801'; -- 공본스터디카페 방화역센터
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '542794617'; -- DCT 스터디카페 신이문점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '640488029'; -- 카공족 낙성대점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '696879359'; -- 디스페이스
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '702615831'; -- 올탑스터디카페 우면점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '710830122'; -- 카공족 노량진1호점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '721765270'; -- 압구정스터디카페
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '723731949'; -- 카공족 강남일원점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '788836215'; -- 가양어썸스터디카페
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '804190082'; -- 워크앤스터디24 쌍문점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '808089448'; -- 리더스스터디카페 상계점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '824638091'; -- M스터디카페 양원역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '831592484'; -- 시작스터디카페 옥수점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '857671490'; -- 카공족 아차산역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '915536204'; -- 24365스터디카페 김포공항캠퍼스
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '920027585'; -- 지공스터디카페 여의도점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '923132851'; -- 띵킹스터디카페 사가정역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '957433836'; -- 초심 시흥힐스테이트점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '997969529'; -- 멘토즈 신정중앙점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1117637010'; -- 스터디하랑 상도점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1298307594'; -- 랭스터디카페 노량진점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1365595831'; -- 카공족 중앙대정문점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1380008384'; -- 카공족 장지역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1432464391'; -- 타임유스터디카페 송파마천역점
UPDATE places SET reward_point = 100 WHERE kakao_place_id = '1778683099'; -- 플랜트스터디카페 금천은행나무라운지
