# 양 그림과 배경 구현

기존 sheep_resting.png를 참고 이미지로 사용해 내장 이미지 생성 기능으로
sheep_grazing_parts.png를 만들었습니다. 기존 sheep_sleeping.png는 수정하지 않았습니다.

생성 요청 요약: 기존 크림색 털·복숭아색 얼굴·거친 갈색 색연필 윤곽과 종이 질감을 유지하고,
투명 배경에 서 있는 양 몸통과 아래를 향한 머리를 서로 떨어진 두 부품으로 제작.
문자·배경·그림자를 추가하지 않음.

파일: app/src/main/res/drawable-nodpi/sheep_grazing_parts.png
몸통 원본 영역: (80,140)~(890,760)
머리 원본 영역: (1097,172)~(1721,664)
원본 크기: 1774×887, RGBA. 이 영역을 GuardianMeadow.kt에서 독립적으로 그립니다.
하늘·언덕·별·별똥별·풀은 Compose Canvas 코드로 그립니다.
