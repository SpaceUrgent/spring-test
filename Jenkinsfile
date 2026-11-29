pipeline {
    agent {
        kubernetes {
            cloud 'kubernetes'
            defaultContainer 'jnlp'

            yaml '''
apiVersion: v1
kind: Pod
spec:
  serviceAccountName: jenkins
  containers:
    - name: git
      image: alpine/git:2.47.2
      command:
        - cat
      tty: true

    - name: kaniko
      image: gcr.io/kaniko-project/executor:v1.24.0-debug
      command:
        - /busybox/cat
      tty: true

    - name: kubectl
      image: alpine:3.20
      command:
        - /bin/sh
        - -c
      args:
        - |
          set -e
          apk add --no-cache curl ca-certificates
          case "$(uname -m)" in
            x86_64) ARCH=amd64 ;;
            aarch64|arm64) ARCH=arm64 ;;
            *) echo "Unsupported architecture"; exit 1 ;;
          esac
          curl -fsSLo /usr/local/bin/kubectl \
            "https://dl.k8s.io/release/v1.31.4/bin/linux/${ARCH}/kubectl"
          chmod +x /usr/local/bin/kubectl
          kubectl version --client
          sleep infinity
      tty: true
'''
        }
    }

    options {
        skipDefaultCheckout(true)
        timestamps()
        disableConcurrentBuilds()
        timeout(time: 20, unit: 'MINUTES')
    }

    environment {
        REGISTRY = 'registry.minikube:80'
        IMAGE_NAME = 'spring-demo'
        IMAGE_TAG = "${BUILD_NUMBER}"
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm

                script {
                    env.GIT_COMMIT_SHORT = sh(
                        script: 'git rev-parse --short=12 HEAD',
                        returnStdout: true
                    ).trim()

                    env.IMAGE_TAG = env.GIT_COMMIT_SHORT

                    echo "Git commit: ${env.GIT_COMMIT_SHORT}"
                    echo "Image tag: ${env.IMAGE_TAG}"
                }
            }
        }

        stage('Build and Test') {
            steps {
                withMaven(
                    maven: 'Maven-3.9.9',
                    mavenLocalRepo: '.repository'
                ) {
                    sh '''
                        java -version
                        mvn -version
                        mvn -B clean verify
                    '''
                }
            }
        }

        stage('Build Image') {
            steps {
                container('kaniko') {
                    sh '''
                        /kaniko/executor \
                          --context="${WORKSPACE}" \
                          --dockerfile="${WORKSPACE}/Dockerfile" \
                          --destination="${REGISTRY}/${IMAGE_NAME}:${IMAGE_TAG}" \
                          --insecure \
                          --skip-tls-verify
                    '''
                }
            }
        }



        stage('Blue-Green Deploy') {
            steps {
                container('kubectl') {
                    script {
                        def namespace = 'jenkins'

                        // Build the image reference at runtime.
                        env.IMAGE = "${env.REGISTRY}/${env.IMAGE_NAME}:${env.IMAGE_TAG}"

                        echo "Deploying image: ${env.IMAGE}"

                        // Find currently active environment.
                        def activeSlot = sh(
                            script: """
                                kubectl get service spring-demo \
                                  -n ${namespace} \
                                  -o jsonpath='{.spec.selector.slot}' \
                                  2>/dev/null || true
                            """,
                            returnStdout: true
                        ).trim()

                        // First deployment: initialize blue.
                        if (!activeSlot) {
                            echo 'No production Service found. Initializing blue environment.'

                            sh """
                                sed 's|IMAGE_PLACEHOLDER|${env.IMAGE}|g' \
                                  k8s/blue-deployment.yaml \
                                  | kubectl apply -n ${namespace} -f -
                            """

                            sh """
                                kubectl rollout status \
                                  deployment/spring-demo-blue \
                                  -n ${namespace} \
                                  --timeout=180s
                            """

                            // Create production and preview Services.
                            sh """
                                kubectl apply -n ${namespace} \
                                  -f k8s/stable-service.yaml

                                kubectl apply -n ${namespace} \
                                  -f k8s/preview-service.yaml
                            """

                            // Verify initial production deployment.
                            sh """
                                kubectl run initial-test-${BUILD_NUMBER} \
                                  -n ${namespace} \
                                  --image=curlimages/curl:8.12.1 \
                                  --restart=Never \
                                  --rm -i \
                                  --command -- \
                                  curl --fail --retry 5 --retry-delay 2 \
                                  --retry-connrefused \
                                  http://spring-demo:9090/actuator/health/readiness
                            """

                            echo 'Initial blue environment successfully initialized.'

                        } else {

                            if (!(activeSlot in ['blue', 'green'])) {
                                error("Unknown active slot: ${activeSlot}")
                            }

                            def targetSlot =
                                activeSlot == 'blue' ? 'green' : 'blue'

                            def deploymentName = "spring-demo-${targetSlot}"

                            echo "Active slot: ${activeSlot}"
                            echo "Target slot: ${targetSlot}"

                            // 1. Deploy to inactive environment.
                            sh """
                                sed 's|IMAGE_PLACEHOLDER|${env.IMAGE}|g' \
                                  k8s/${targetSlot}-deployment.yaml \
                                  | kubectl apply -n ${namespace} -f -
                            """

                            // 2. Wait for candidate to become healthy.
                            sh """
                                kubectl rollout status \
                                  deployment/${deploymentName} \
                                  -n ${namespace} \
                                  --timeout=180s
                            """

                            // 3. Point preview Service to candidate.
                            sh """
                                kubectl patch service spring-demo-preview \
                                  -n ${namespace} \
                                  --type=merge \
                                  -p '{"spec":{"selector":{
                                    "app":"spring-demo",
                                    "slot":"${targetSlot}"
                                  }}}'
                            """

                            // 4. Test candidate.
                            sh """
                                kubectl run smoke-test-${BUILD_NUMBER} \
                                  -n ${namespace} \
                                  --image=curlimages/curl:8.12.1 \
                                  --restart=Never \
                                  --rm -i \
                                  --command -- \
                                  curl --fail --retry 5 --retry-delay 2 \
                                  --retry-connrefused \
                                  http://spring-demo-preview:9090/actuator/health/readiness
                            """

                            // 5. Switch production traffic.
                            try {
                                sh """
                                    kubectl patch service spring-demo \
                                      -n ${namespace} \
                                      --type=merge \
                                      -p '{"spec":{"selector":{
                                        "app":"spring-demo",
                                        "slot":"${targetSlot}"
                                      }}}'
                                """

                                // 6. Verify production.
                                sh """
                                    kubectl run production-test-${BUILD_NUMBER} \
                                      -n ${namespace} \
                                      --image=curlimages/curl:8.12.1 \
                                      --restart=Never \
                                      --rm -i \
                                      --command -- \
                                      curl --fail --retry 5 --retry-delay 2 \
                                      --retry-connrefused \
                                      http://spring-demo:9090/actuator/health/readiness
                                """

                                echo "Deployment successful. Active slot: ${targetSlot}"

                            } catch (Exception e) {
                                echo 'Production verification failed!'
                                echo "Restoring traffic to ${activeSlot}"

                                sh """
                                    kubectl patch service spring-demo \
                                      -n ${namespace} \
                                      --type=merge \
                                      -p '{"spec":{"selector":{
                                        "app":"spring-demo",
                                        "slot":"${activeSlot}"
                                      }}}'
                                """

                                throw e
                            }
                        }
                    }
                }
            }
        }
    }

    post {
        failure {
            container('kubectl') {
                sh '''
                    echo "===== Deployment ====="
                    kubectl describe deployment spring-demo -n jenkins || true

                    echo "===== Pods ====="
                    kubectl get pods -n jenkins -o wide || true

                    echo "===== Pod descriptions ====="
                    kubectl describe pods -n jenkins -l app=spring-demo || true

                    echo "===== Application logs ====="
                    kubectl logs -n jenkins -l app=spring-demo \
                        --all-containers=true --tail=200 || true

                    echo "===== Events ====="
                    kubectl get events -n jenkins \
                        --sort-by=.lastTimestamp || true
                '''
            }
        }
    }
}
